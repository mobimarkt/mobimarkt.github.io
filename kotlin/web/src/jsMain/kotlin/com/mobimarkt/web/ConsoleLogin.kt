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
    val mobile = params.get("continue") == "mobile"
    var register by remember { mutableStateOf(create) }
    var resume by remember { mutableStateOf(create && params.get("resume") == "1") }
    var company by remember { mutableStateOf(false) }
    val ready = session?.flag("oidcAvailable") == true
    val signup = local("Create account", "Hesap oluştur")
    val login = t("Sign in")
    Div({ classes("account-entry") }) {
        if (pages) {
            // Pages only links to the account service. Personal data stays on the HTTPS console.
            Div({ classes("account-proof") }) {
                Span { Text(local("Two-factor authentication required", "İki faktörlü doğrulama zorunlu")) }
                Small { Text(local("Sign in with your password and an authenticator code on the secure console.",
                    "Güvenli konsolda parolanız ve doğrulayıcı kodunuzla giriş yapın.")) }
            }
            if (console.isNotEmpty()) {
                val next = if (mobile) "?continue=mobile" else ""
                A(href = console + (if (create) "/register" else "/sign-in") + next,
                    attrs = { classes("account-submit"); attr("rel","noreferrer") }) {
                    Text(if (create) signup else login); Icon("arrow")
                }
                A(href = console + (if (create) "/sign-in" else "/register") + next,
                    attrs = { classes("account-toggle"); attr("rel","noreferrer") }) { Text(if (create) login else signup) }
            } else Small({ classes("unavailable") }) {
                Text(local("Account access is not configured on this site yet.", "Bu sitede hesap erişimi henüz yapılandırılmadı."))
            }
        } else if (session == null) {
            P { buttonText("Loading") }
        } else if (session.string("name").isNotBlank()) {
            P { Text(session.string("email").ifBlank { session.string("name") }) }
            Cta("Open workspace", session.string("home").takeIf { it.isNotBlank() }?.let { "/w/$it/projects" } ?: "/workspace")
            SignOut()
        } else {
            Div({ classes("entry-tabs") }) {
                listOf(false to login, true to signup).forEach { (mode, caption) ->
                    Button({ classes("account-toggle"); attr("aria-pressed", (mode == register).toString())
                        onClick { register = mode; resume = false } }) { Text(caption) }
                }
            }
            when (params.get("notice")) {
                "incomplete" -> Message(local("Account setup is incomplete. Confirm your details and verify both factors.",
                    "Hesap kurulumu tamamlanmadı. Bilgilerinizi girip iki faktörü de doğrulayın."), true)
                "expired" -> Message(local("Verification expired. Start again.", "Doğrulama süresi doldu. Yeniden başlayın."), true)
                "canceled" -> Message(local("Verification canceled. No new account was created.",
                    "Doğrulama iptal edildi. Yeni hesap oluşturulmadı."))
                "mfa" -> Message(local("Sign in with your password and a fresh code.",
                    "Parolanız ve yeni bir doğrulama koduyla giriş yapın."), true)
                "email" -> Message(local("Verify your email first.", "Önce e-postanızı doğrulayın."), true)
                "mismatch" -> Message(local("Use the same email address on both screens.", "İki ekranda da aynı e-posta adresini kullanın."), true)
                "profile" -> Message(local("Check the name and email fields.", "Ad ve e-posta alanlarını kontrol edin."), true)
                "limit" -> Message(local("Too many attempts. Wait a minute and try again.", "Çok fazla deneme yapıldı. Bir dakika sonra tekrar deneyin."), true)
                "unavailable" -> Message(local("The sign-in service is unavailable. Try again later.", "Giriş hizmetine ulaşılamıyor. Daha sonra tekrar deneyin."), true)
                "retry" -> Message(local("Please start again.", "Lütfen yeniden başlayın."), true)
            }
            if (session.flag("enrollmentPending")) {
                Message(local("Setup is still pending. No account has been created.",
                    "Kurulum henüz tamamlanmadı. Hesap oluşturulmadı."))
                Form(attrs = { attr("method","post"); attr("action","/auth/cancel") }) {
                    Button({ type(ButtonType.Submit); classes("account-toggle") }) {
                        Text(local("Cancel account setup", "Hesap kurulumunu iptal et"))
                    }
                }
            }
            val action = when { resume -> "resume"; register -> "register"; else -> "login" }
            val resumeTitle = local("Finish account setup", "Hesap kurulumunu tamamla")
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
                        Small { Text(if (register) local("Verify your email, set a password and connect an authenticator. Your account is created only after you sign in with your password and a fresh code.",
                            "E-postanızı doğrulayın, parola oluşturun ve doğrulayıcı uygulamanızı bağlayın. Hesabınız ancak parola ve güncel kodla giriş yaptığınızda oluşturulur.")
                            else local("Enter your password and authenticator code on the secure sign-in page.",
                            "Sonraki güvenli ekranda parolanızı ve doğrulayıcı uygulamanızdaki kodu girin.")) }
                    }
                }
                Button({ type(ButtonType.Submit); classes("account-submit"); if (!ready) disabled() }) {
                    Text(when { resume -> resumeTitle; register -> signup; else -> login }); Icon("arrow")
                }
            }
            if (ready && register) Button({ type(ButtonType.Button); classes("account-toggle")
                onClick { resume = !resume } }) {
                Text(if (resume) local("Start a new registration","Yeni kayıt başlat")
                    else local("Continue an unfinished registration","Yarım kalan kayda devam et"))
            }
            if (!ready) Small({ classes("unavailable") }) {
                Text(local("Account access is not configured on this site yet.", "Bu sitede hesap erişimi henüz yapılandırılmadı."))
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
