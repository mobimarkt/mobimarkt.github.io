package com.mobimarkt.web

import androidx.compose.runtime.*
import kotlinx.browser.window
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.web.dom.*

@Composable
internal fun ConsoleHeader(language: (String) -> Unit) {
    Header({ classes("pd-top","hub-top") }) {
        A(href = "./", attrs = { classes("pd-brand") }) {
            Img("brand/mobimarkt-mark.png",""); Text("Mobimarkt")
        }
        Div({ classes("pd-tools") }) {
            A(href = repoUrl, attrs = { attr("target","_blank"); attr("rel","noopener noreferrer"); attr("aria-label","GitHub") }) {
                Icon("github"); Span { Text("GitHub") }
            }
            Div({ classes("pd-language") }) {
                Icon("globe")
                Choices("Language", Locale.current, Languages.toList(), language)
            }
        }
    }
}

@Composable
internal fun Welcome(pages: Boolean, session: JsonObject?, language: (String) -> Unit, error: String) {
    val create = requestedAccount() == "register" || window.location.pathname == "/register"
    Div({ classes("pd","pd-full","welcome") }) {
        ConsoleHeader(language)
        Main({ id("main"); classes("welcome-grid") }) {
            Div({ classes("welcome-left") }) {
                Section({ classes("signin-card") }) {
                    Div({ classes("signin-heading") }) {
                        Div {
                            H1 { Text("Mobimarkt Console") }
                            P { Text(local("Manage your apps, store listings and releases.",
                                "Uygulamalarınızı, mağaza girişlerinizi ve sürümlerinizi yönetin.")) }
                        }
                        Img("brand/setup.svg","")
                    }
                    if (error.isNotEmpty()) Message(error, true)
                    else AccountEntry(session, pages, create)
                }
                A(href = "./#apps", attrs = { classes("guest-link") }) {
                    Icon("grid")
                    Div {
                        Span { Text(local("Explore the console", "Paneli keşfet")) }
                        Small { Text(local("Demo apps and local plans · No sign-in required", "Demo uygulamalar ve yerel planlar · Giriş gerekmez")) }
                    }
                    Icon("arrow")
                }
                if (session?.flag("demoAvailable") == true) A(href = "/demo") { Text(t("Open demo")) }
            }
            StoreDirectory()
        }
    }
}
