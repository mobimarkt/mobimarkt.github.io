package com.mobimarkt.web

import androidx.compose.runtime.*
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.web.attributes.*
import org.jetbrains.compose.web.dom.*
import org.w3c.dom.url.URLSearchParams

private val params get() = URLSearchParams(window.location.search)
internal fun requestedAccount(): String = when (params.get("console")) {
    "login" -> "login"
    "register" -> "register"
    else -> ""
}

@Composable
internal fun AccountEntry(session: JsonObject?, pages: Boolean, create: Boolean) {
    val base = document.querySelector("base[data-pages]")
    val console = if (pages) base?.getAttribute("data-console").orEmpty() else window.location.origin
    val external = session?.string("loginOrigin").orEmpty().takeIf { it.isNotBlank() && it != console }
    val mobile = params.get("continue") == "mobile"
    var register by remember { mutableStateOf(create) }
    var company by remember { mutableStateOf(false) }
    val ready = if (pages) console.isNotBlank() else session?.flag("oidcAvailable") == true
    val signup = local("Create account", "Hesap oluştur")
    val login = t("Sign in")
    Div({ classes("account-entry") }) {
        if (!pages && session == null) {
            P { buttonText("Loading") }
        } else if (!pages && session != null && session.string("name").isNotBlank()) {
            P { Text(session.string("email").ifBlank { session.string("name") }) }
            Cta("Open workspace", session.string("home").takeIf { it.isNotBlank() }?.let { "/w/$it/projects" } ?: "/workspace")
            SignOut()
        } else {
            Div({ classes("entry-tabs") }) {
                listOf(false to login, true to signup).forEach { (mode, caption) ->
                    Button({ classes("account-toggle"); attr("aria-pressed", (mode == register).toString())
                        onClick { register = mode } }) { Text(caption) }
                }
            }
            when (params.get("notice")) {
                "registered" -> Message(local("Email verified. Sign in to finish authenticator setup.",
                    "E-posta doğrulandı. Doğrulayıcı kurulumunu tamamlamak için giriş yapın."))
                "mfa" -> Message(local("Sign in with your password and a fresh code.",
                    "Parolanız ve yeni bir doğrulama koduyla giriş yapın."), true)
                "email" -> Message(local("Verify your email first.", "Önce e-postanızı doğrulayın."), true)
                "retry" -> Message(local("Please start again.", "Lütfen yeniden başlayın."), true)
            }
            val action = if (register) "register" else "login"
            if (external != null && ready) {
                A(href = external + "/?console=" + action + if (mobile) "&continue=mobile" else "",
                    attrs = { classes("account-submit") }) { Text(if (register) signup else login) }
            } else {
                Form(attrs = {
                    classes("account-form")
                    attr("method","post")
                    if (ready) attr("action","$console/auth/start") else onSubmit { it.preventDefault() }
                }) {
                    Input(InputType.Hidden, attrs = { attr("name","action"); value(action) })
                    Input(InputType.Hidden, attrs = { attr("name","continue"); value(if (mobile) "/mobile/connect" else "/workspace") })
                    if (register) {
                        Div({ classes("profile-switch") }) {
                            listOf(false to local("Individual","Bireysel"), true to local("Company","Şirket")).forEach { (mode, caption) ->
                                Button({ type(ButtonType.Button); attr("aria-pressed",(company == mode).toString())
                                    onClick { company = mode } }) { Icon(if (mode) "store" else "group"); Text(caption) }
                            }
                        }
                        Input(InputType.Hidden, attrs = { attr("name","accountType"); value(if (company) "company" else "individual") })
                        if (company) ProfileField(local("Legal company name","Şirketin ticari unvanı"), "company","organization",ready)
                        ProfileField(if (company) local("Contact name","Yetkili adı soyadı") else local("Full name","Ad soyad"), "fullName","name",ready)
                    }
                    ProfileField(if (register && company) local("Work email","Kurumsal e-posta") else local("Email address","E-posta adresi"),
                        "email","email",ready)
                    Div({ classes("account-proof") }) {
                        Icon("lock")
                        Div {
                            Span({ classes("pd-strong") }) { Text(local("Two-factor authentication required","İki faktörlü doğrulama zorunlu")) }
                            Small { Text(if (register) local("Set a password, verify your email and pair an authenticator on the secure sign-up page.",
                                "Güvenli kayıt sayfasında parola oluşturun, e-postanızı doğrulayın ve doğrulayıcı uygulamanızı bağlayın.")
                                else local("Enter your password and authenticator code on the secure sign-in page.",
                                "Sonraki güvenli ekranda parolanızı ve doğrulayıcı uygulamanızdaki kodu girin.")) }
                        }
                    }
                    Button({ type(ButtonType.Submit); classes("account-submit"); if (!ready) disabled() }) {
                        Text(if (register) signup else login); Icon("arrow")
                    }
                }
                if (!ready) Small({ classes("unavailable") }) {
                    Text(local("Account access is not configured on this site yet.", "Bu sitede hesap erişimi henüz yapılandırılmadı."))
                }
            }
        }
    }
}

@Composable
private fun ProfileField(caption: String, field: String, fill: String, ready: Boolean) {
    key(field) {
        Label(attrs = { classes("field") }) {
            Span { Text(caption) }
            Input(if (field == "email") InputType.Email else InputType.Text, attrs = {
                attr("name",field); attr("autocomplete",fill); attr("maxlength",if (field == "email") "254" else "100")
                attr("required",""); if (!ready) disabled()
            })
        }
    }
}

@Composable
internal fun SignOut() {
    Form(attrs = { attr("method","post"); attr("action","/auth/logout") }) {
        Button(attrs = { classes("btn","secondary"); type(ButtonType.Submit) }) { buttonText("Sign out") }
    }
}
