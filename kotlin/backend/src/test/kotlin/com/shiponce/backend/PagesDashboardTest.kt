package com.shiponce.backend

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
    @Test fun pagesRootAndForkSupportOfflinePlanning() {
        val executable = System.getenv("SHIPONCE_BROWSER_EXECUTABLE")
        val root = Path.of("../web/build/pages").toAbsolutePath().normalize()
        assumeTrue(!executable.isNullOrBlank() && Files.exists(root.resolve("index.html")))
        val base = "https://shiponce.github.io/"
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
                assertThat(page.locator(".pd-brand")).hasText("ShipOnce")
                page.navigate(base)
                assertThat(page.locator(".pd-brand")).hasText("ShipOnce")
                assertThat(page.locator("link[rel=canonical]")).hasAttribute("href", base)
                assertThat(page.locator("meta[property='og:url']")).hasAttribute("content", base)
                assertThat(page.locator("meta[property='og:image']")).hasAttribute("content", base + "brand/social.png")
                assertThat(page.locator(".pd-tools a[aria-label=GitHub]")).hasAttribute("href", "https://github.com/shiponce/shiponce.github.io")
                assertEquals("ShipOnce — Dashboard", page.title())
                assertTrue(Files.isRegularFile(root.resolve("brand/social.png")))
                val progress = page.locator("progress")
                val modal = page.locator("dialog")
                val rows = page.locator(".pd-stores .pd-store")
                assertThat(rows).hasCount(8)
                page.locator(".pd-links").getByText("Connection requirements").click()
                assertThat(modal).containsText("Google Play Developer API")
                page.keyboard().press("Escape")
                assertThat(progress).hasAttribute("max", "12")
                assertThat(progress).hasAttribute("value", "7")
                assertThat(page.locator(".pd-track")).hasCount(5)
                page.locator(".pd-side").getByText("Production").click()
                assertThat(page.locator(".pd-step:disabled")).hasCount(5)
                page.locator(".pd-side").getByText("Dashboard").click()
                page.getByLabel("Hide completed").check()
                assertThat(page.locator(".pd-step")).hasCount(5)
                page.getByText("Data safety").click()
                val complete = modal.locator(".pd-buttons").getByText("Mark complete")
                assertThat(complete).isDisabled()
                modal.locator("textarea").fill("No collection")
                complete.click()
                assertThat(progress).hasAttribute("value", "8")
                page.reload()
                assertThat(progress).hasAttribute("value", "8")
                for (i in 1..7) {
                    rows.nth(i).click()
                    assertThat(page.locator(".pd-intro p")).containsText(com.shiponce.contracts.StoreCatalog[i].name)
                    if (i == 1) assertThat(page.locator(".pd-side")).containsText("TestFlight")
                    else assertThat(page.locator(".pd-primary")).containsText("Beta testing")
                }
                rows.first().click()
                for (item in listOf("Government apps", "Financial features", "Health apps", "Trader status")) {
                    page.locator(".pd-step").getByText(item).click()
                    modal.locator("select").selectOption(if (item == "Trader status") "na" else "no")
                    complete.click()
                    assertThat(modal).hasCount(0)
                }
                assertThat(progress).hasAttribute("value", "12")
                page.locator(".pd-side").getByText("Production").click()
                assertThat(page.locator(".pd-step:disabled")).hasCount(4)
                page.locator(".pd-step").first().click()
                modal.locator("input").fill("TR")
                complete.click()
                assertThat(page.locator(".pd-step:disabled")).hasCount(3)
                page.locator(".pd-step").nth(1).click()
                modal.locator("input").fill("42")
                complete.click()
                assertThat(page.locator(".pd-step:disabled")).hasCount(2)
                page.locator(".pd-step").first().click()
                modal.getByText("Reopen").click()
                assertThat(page.locator(".pd-step:disabled")).hasCount(4)
                page.locator(".pd-step").first().click()
                complete.click()
                assertThat(page.locator(".pd-step:disabled")).hasCount(3)
                page.locator(".pd-heading").getByText("Create release").click()
                modal.getByLabel("Version").fill("2.0.0")
                modal.locator(".pd-buttons").getByText("Create release").click()
                assertThat(page.locator(".pd-overview .pd-card")).hasCount(8)
                page.locator(".pd-side").getByText("Production").click()
                assertThat(page.locator(".pd-step:disabled")).hasCount(4)
                page.locator(".pd-heading select").selectOption("1.0.0")
                assertThat(page.locator(".pd-step:disabled")).hasCount(3)
                page.locator(".pd-app").click()
                modal.getByText("Add app").click()
                modal.getByLabel("App name").fill("Fresh")
                modal.getByText("Create").click()
                assertThat(progress).hasAttribute("value", "0")
                page.getByLabel("Language").selectOption("tr")
                page.setViewportSize(375,812)
                page.locator(".pd-pick-store").click()
                modal.getByText("Apple App Store").click()
                assertThat(page.locator(".pd-primary")).containsText("Ön sipariş")
                page.reload()
                assertThat(page.locator(".pd-compact-app")).containsText("Fresh")
                assertThat(page.locator(".pd-pick-store")).containsText("Apple App Store")
                assertEquals(375, (page.evaluate("document.documentElement.scrollWidth") as Number).toInt())
                assertTrue(errors.isEmpty(), errors.joinToString("\n"))
                // Fake the widget only in this isolated browser. No cloud or user account is touched.
                val console = "https://console.shiponce.example"
                val configured = Files.readString(root.resolve("index.html"))
                    .replace(Regex("""<base [^>]*>"""), """<base href="./" data-pages="true" data-console="$console" data-sitekey="synthetic-key">""")
                    .replace(Regex("""form-action [^;]+;"""), "form-action $console/auth/start;")
                    .replace("connect-src 'none'", "script-src 'self' https://challenges.cloudflare.com; frame-src https://challenges.cloudflare.com; connect-src 'self'")
                page.route(base+"?console=register") { route ->
                    route.fulfill(Route.FulfillOptions().setContentType("text/html").setBody(configured))
                }
                page.route("https://challenges.cloudflare.com/turnstile/**") { route ->
                    route.fulfill(Route.FulfillOptions().setContentType("text/javascript")
                        .setBody("""window.turnstile={render:(el,opts)=>{window.expireTest=opts['expired-callback'];opts.callback('test-'+opts.action);return 'test'},remove:()=>{}}"""))
                }
                page.route("$console/auth/start") { route ->
                    route.fulfill(Route.FulfillOptions().setContentType("text/plain").setBody("Test only"))
                }
                page.navigate(base+"?console=register")
                assertThat(page.locator(".account-submit")).hasText("Hesap oluştur")
                assertThat(page.locator(".account-submit")).isEnabled()
                page.evaluate("window.expireTest()")
                assertThat(page.locator(".account-submit")).isDisabled()
                page.getByText("Tekrar dene").click()
                assertThat(page.locator(".account-submit")).isEnabled()
                page.locator(".account-toggle").click()
                assertThat(page.locator(".account-submit")).hasText("Giriş yap")
                val submit = page.waitForRequest("$console/auth/start") { page.locator(".account-submit").click() }
                assertEquals("POST", submit.method())
                assertEquals("https://shiponce.github.io", submit.headers()["origin"])
                assertTrue(submit.postData().orEmpty().contains("cf-turnstile-response=test-login"))
                assertTrue(errors.isEmpty(), errors.joinToString("\n"))
            }
        }
    }
}
