package com.mobimarkt.backend

import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Playwright
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class PagesDashboardTest {
    @Test fun pagesRootAndForkOnlyOfferAccountAccess() {
        val executable = System.getenv("MOBIMARKT_BROWSER_EXECUTABLE")
        val root = Path.of("../web/build/pages").toAbsolutePath().normalize()
        assumeTrue(!executable.isNullOrBlank() && Files.exists(root.resolve("index.html")))
        val base = "https://mobimarkt.github.io/"
        val fork = "https://example.invalid/a-fork/"
        val errors = mutableListOf<String>()
        Playwright.create().use { pw ->
            pw.chromium().launch(BrowserType.LaunchOptions().setExecutablePath(Path.of(executable!!)).setHeadless(true)).use { browser ->
                val page = browser.newPage()
                page.setDefaultTimeout(6000.0)
                page.onPageError { errors.add(it) }
                page.onConsoleMessage { if (it.type() == "error") errors.add(it.text()) }
                // Serve exactly the Pages artifact. Fail unexpected network and root-relative requests.
                page.route("**/*") { route ->
                    val url = route.request().url()
                    val prefix = if (url.startsWith(fork)) fork else base
                    val path = root.resolve(url.removePrefix(prefix).ifEmpty { "index.html" }).normalize()
                    if (url.startsWith(prefix) && path.startsWith(root) && Files.isRegularFile(path)) {
                        route.fulfill(Route.FulfillOptions().setPath(path))
                    } else {
                        errors.add(url)
                        route.abort()
                    }
                }
                page.navigate(fork)
                assertThat(page.locator(".pd-brand")).hasText("Mobimarkt")
                page.navigate(base)
                assertThat(page.locator(".pd-brand")).hasText("Mobimarkt")
                assertThat(page.locator("link[rel=canonical]")).hasAttribute("href", base)
                assertThat(page.locator("meta[property='og:url']")).hasAttribute("content", base)
                assertThat(page.locator("meta[property='og:image']")).hasAttribute("content", base + "brand/social.png")
                assertThat(page.locator(".pd-tools a[aria-label=GitHub]")).hasAttribute("href", "https://github.com/mobimarkt/mobimarkt.github.io")
                assertEquals("Mobimarkt — Console", page.title())
                assertThat(page.locator(".fee-list .fee-row")).hasCount(8)
                page.locator(".filter-pills button").nth(1).click()
                assertThat(page.locator(".fee-list .fee-row")).hasCount(2)
                assertThat(page.locator(".fee-list")).containsText("Huawei AppGallery")
                assertThat(page.locator(".fee-list")).containsText("Samsung Galaxy Store")
                page.getByLabel("Language").selectOption("tr")
                page.setViewportSize(375,812)
                for (path in listOf("#apps","#planner")) {
                    page.navigate(base+path)
                    page.reload()
                    assertThat(page.locator(".account-form,input[name=email],form")).hasCount(0)
                    assertThat(page.locator(".guest-link,.inventory-row,.pd-heading,a[href='/demo']")).hasCount(0)
                    assertThat(page.locator(".account-proof")).containsText("İki faktörlü")
                    assertEquals(375,(page.evaluate("document.documentElement.scrollWidth") as Number).toInt())
                }
                assertTrue(errors.isEmpty(), errors.joinToString("\n"))
                // Render a configured Pages build and intercept the link to an isolated console.
                val console = "https://console.mobimarkt.example"
                val configured = Files.readString(root.resolve("index.html"))
                    .replace(Regex("""<base [^>]*>"""), """<base href="./" data-pages="true" data-console="$console">""")
                assertTrue(configured.contains("form-action 'none'"))
                page.route(base+"?console=register") { route ->
                    route.fulfill(Route.FulfillOptions().setContentType("text/html").setBody(configured))
                }
                page.navigate(base+"?console=register")
                assertThat(page.locator("form,input[name=email]")).hasCount(0)
                assertThat(page.locator(".account-submit")).hasAttribute("href","$console/register")
                assertThat(page.locator(".account-toggle")).hasAttribute("href","$console/sign-in")
                page.route("$console/**") { route ->
                    val path = route.request().url().removePrefix("$console/")
                    when (path) {
                        "register" -> route.fulfill(Route.FulfillOptions().setContentType("text/html")
                            .setBody(Files.readString(root.resolve("../dist/js/productionExecutable/index.html"))))
                        "api/console/session" -> route.fulfill(Route.FulfillOptions().setContentType("application/json")
                            .setBody("""{"demoAvailable":false,"oidcAvailable":true,"workspaces":[]}"""))
                        "auth/start" -> route.fulfill(Route.FulfillOptions().setContentType("text/plain").setBody("Test only"))
                        else -> {
                            val file = root.resolve(path).normalize()
                            if (file.startsWith(root) && Files.isRegularFile(file)) route.fulfill(Route.FulfillOptions().setPath(file))
                            else { errors.add(path); route.abort() }
                        }
                    }
                }
                page.locator(".account-submit").click()
                page.waitForURL("$console/register")
                page.getByLabel("Language").selectOption("tr")
                assertThat(page.locator(".account-submit")).hasText("Hesap oluştur")
                assertThat(page.locator(".account-submit")).isEnabled()
                assertThat(page.locator(".account-form input[name=fullName]")).hasCount(1)
                assertThat(page.locator(".account-form input[name=company]")).hasCount(0)
                page.locator(".profile-switch button").last().click()
                assertThat(page.locator(".account-form input[name=company]")).hasCount(1)
                assertThat(page.locator(".account-form input[name=accountType]")).hasValue("company")
                assertThat(page.locator(".account-form input[name=action]")).hasValue("register")
                page.getByText("Yarım kalan kayda devam et").click()
                assertThat(page.locator(".account-form input[name=action]")).hasValue("resume")
                assertThat(page.locator(".account-submit")).hasText("Hesap kurulumunu tamamla")
                assertThat(page.locator(".account-proof")).containsText("güncel kodla giriş")
                assertThat(page.locator("iframe")).hasCount(0)
                page.locator(".account-toggle").first().click()
                assertThat(page.locator(".account-submit")).hasText("Giriş yap")
                assertThat(page.locator("input[name=company]")).hasCount(0)
                page.locator("input[name=email]").fill("test@example.org")
                val submit = page.waitForRequest("$console/auth/start") { page.locator(".account-submit").click() }
                assertEquals("POST", submit.method())
                assertEquals(console, submit.headers()["origin"])
                assertEquals("action=login&continue=%2Fworkspace&email=test%40example.org", submit.postData())
                assertTrue(errors.isEmpty(), errors.joinToString("\n"))
            }
        }
    }
}
