package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.StoreInfo
import kotlinx.browser.document
import org.jetbrains.compose.web.dom.*

private val paths = mapOf(
    "menu" to "M3 6h18M3 12h18M3 18h18",
    "grid" to "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z",
    "layers" to "M2 7l10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5",
    "document" to "M5 2h10l4 4v16H5zM14 2v5h5M9 11h6M9 15h6M9 19h3",
    "store" to "M3 10l2-7h14l2 7a3 3 0 0 1-6 0 3 3 0 0 1-6 0 3 3 0 0 1-6 0M5 13v8h14v-8M9 10l1-7M15 10l-1-7M10 21v-5h4v5",
    "flask" to "M8 2h8M10 2v7L4 19q-1 3 2 3h12q3 0 2-3L14 9V2M7 14h10",
    "group" to "M3 20v-2q0-4 6-4t6 4v2M9 4a3.5 3.5 0 1 0 .01 0M16 5a3 3 0 0 1 0 6M18 14q4 1 4 4v2",
    "globe" to "M12 2a10 10 0 1 0 .01 0M2 12h20M12 2q-8 10 0 20 8-10 0-20",
    "calendar" to "M5 4h14q2 0 2 2v13q0 2-2 2H5q-2 0-2-2V6q0-2 2-2M3 9h18M7 2v4M17 2v4M8 15l3 3 5-5",
    "rocket" to "M8 12Q13 2 22 2q0 9-10 14zM9 10H3l4-4h5M14 15v6l4-4v-5M7 15q-4 0-5 7 7-1 7-5M16 6.5a1.6 1.6 0 1 0 .01 0",
    "settings" to "M10 2h4l.6 2.7 2.1.9 2.5-1.3 2.1 3.6-2 2v3.8l2 2-2.1 3.6-2.5-1.2-2.1.9-.6 3h-4l-.6-3-2.1-.9-2.5 1.2-2.1-3.6 2-2V10l-2-2 2.1-3.6 2.5 1.3 2.1-.9zM12 8.5a3.5 3.5 0 1 0 .01 0",
    "book" to "M12 6Q7 3 2 5v14q5-2 10 1 5-3 10-1V5q-5-2-10 1v14",
    "help" to "M12 2a10 10 0 1 0 .01 0M9 9a3 3 0 1 1 5 2.3q-2 1.4-2 2.7M12 17h.01",
    "down" to "M6 9l6 6 6-6", "up" to "M6 15l6-6 6 6", "right" to "M9 6l6 6-6 6",
    "arrow" to "M4 12h16M13 5l7 7-7 7", "check" to "M4.5 12l5 5 10-10",
    "external" to "M14 3h7v7M21 3L10 14M10 5H4v15h15v-6",
    "device" to "M3 4h18v13H3zM8 21h8M12 17v4",
    "close" to "M6 6l12 12M6 18L18 6", "plus" to "M5 12h14M12 5v14",
    "lock" to "M5 10h14v11H5zM8 10V7a4 4 0 1 1 8 0v3M12 14v3"
)

@Composable
internal fun Icon(name: String) {
    key(name) {
        Span({
            classes("pd-icon", "ico-" + name)
            attr("aria-hidden", "true")
            if (name != "github") ref { node ->
                val ns = "http://www.w3.org/2000/svg"
                val svg = document.createElementNS(ns, "svg")
                svg.setAttribute("viewBox", "0 0 24 24")
                val line = document.createElementNS(ns, "path")
                line.setAttribute("d", paths.getValue(name))
                svg.appendChild(line)
                node.appendChild(svg)
                onDispose { node.removeChild(svg) }
            }
        })
    }
}

@Composable
internal fun StoreMark(store: StoreInfo) {
    Span({ classes("pd-logo", "logo-" + store.id); attr("aria-hidden", "true") })
}

@Composable
internal fun AppMark(app: PlannerApp) {
    Span({ classes("pd-app-mark"); attr("aria-hidden", "true") }) {
        if (app.demo) Img("brand/notes.svg", "") else Text(app.name.take(1).uppercase())
    }
}
