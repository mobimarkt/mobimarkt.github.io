package com.shiponce.web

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
    val caption = if (register) local("Create account", "Hesap oluştur") else t("Sign in")
    Div({ classes("account-entry") }) {
        if (!pages && session == null) {
            P { buttonText("Loading") }
        } else if (!pages && session != null && session.string("name").isNotBlank() && !session.flag("demo")) {
            P { Text(session.string("email")) }
            Cta("Open workspace", "/workspace")
            SignOut()
        } else if (console.isBlank() || (!pages && session?.flag("oidcAvailable") != true)) {
            P { Text(local("Account access is not configured on this site. Your current plans stay in this browser.",
                "Bu sitede hesap erişimi henüz yapılandırılmadı. Mevcut planlarınız bu tarayıcıda kalır.")) }
            External(repoUrl + "/blob/main/docs/accounts.md", local("Console setup guide", "Konsol kurulum rehberi"))
        } else {
            when (params.get("notice")) {
                "registered" -> Message(local("Email verified. Sign in to finish setting up your authenticator.",
                    "E-posta doğrulandı. Doğrulayıcı kurulumunu tamamlamak için oturum açın."))
                "mfa" -> Message(local("Sign in again using your password and a fresh authenticator code.",
                    "Parolanızla ve doğrulayıcı uygulamanızdaki yeni kodla tekrar giriş yapın."))
                "email" -> Message(local("Verify your email first.", "Önce e-posta adresinizi doğrulayın."), true)
                "retry" -> Message(local("Sign-in expired or was cancelled. Try again.", "Giriş süresi doldu veya işlem iptal edildi. Tekrar deneyin."), true)
            }
            P { Text(if (register) local("Create a private workspace for your apps and store listings. Verify your email, then set up an authenticator app.",
                "Uygulamalarınız ve mağaza girişleriniz için kişisel bir alan oluşturun. E-postanızı doğrulayın, ardından doğrulayıcı uygulamanızı kurun.")
                else local("Access your apps, listings and release plans with your ShipOnce account.",
                    "ShipOnce hesabınızla uygulamalarınıza, mağaza girişlerinize ve yayın planlarınıza erişin.")) }
            Div({ classes("account-proof") }) {
                Span({ classes("pd-strong") }) { Text(local("Two-factor authentication required", "İki faktörlü doğrulama zorunlu")) }
                Small { Text(local("Enter your password and an authenticator app code on each sign-in.",
                    "Her girişte parolanızı ve doğrulayıcı uygulamanızdan aldığınız kodu girin.")) }
            }
            val action = if (register) "register" else "login"
            if (external != null) {
                A(href = external + "/?console=" + action + if (mobile) "&continue=mobile" else "",
                    attrs = { classes("btn","primary") }) { Text(caption) }
            } else {
                Form(attrs = {
                    classes("account-form")
                    attr("method","post")
                    attr("action","$console/auth/start")
                }) {
                    Input(InputType.Hidden, attrs = { attr("name","action"); value(action) })
                    Input(InputType.Hidden, attrs = { attr("name","continue"); value(if (mobile) "/mobile/connect" else "/workspace") })
                    Button({ type(ButtonType.Submit); classes("account-submit") }) { Text(caption) }
                }
            }
            Button({ classes("account-toggle"); type(ButtonType.Button); onClick { register = !register } }) {
                Text(if (register) local("Already have an account? Sign in", "Hesabınız var mı? Giriş yapın")
                    else local("Create account", "Hesap oluştur"))
            }
            if (pages) Small { Text(local("Local plans stay on this device. No credentials are saved in the planner.",
                "Yerel planlar bu cihazda kalır. Giriş bilgileriniz planlayıcıya kaydedilmez.")) }
        }
    }
}

@Composable
internal fun SignOut() {
    Form(attrs = { attr("method","post"); attr("action","/auth/logout") }) {
        Button(attrs = { classes("btn","secondary"); type(ButtonType.Submit) }) { buttonText("Sign out") }
    }
}
