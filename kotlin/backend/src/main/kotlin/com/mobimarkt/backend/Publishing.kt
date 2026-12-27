package com.mobimarkt.backend

import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** A trusted broker mounts a short-lived authorization for one exact, inspected target.
 * Neither the inventory reader nor any public request can provision this file. */
@Serializable
internal class PublishPermit(
    val connectorStatus: String, val accountStatus: String, val accountId: String, val evidenceId: String,
    val snapshotHash: String, val expiresAt: String, val accessToken: String,
    val previousCodes: List<String>? = null,
    val appleBuild: String = "", val appleDestination: String = "", val galaxyBinary: String = ""
) {
    fun description() = buildJsonObject {
        put("connectorStatus", connectorStatus)
        put("accountStatus", accountStatus)
        put("accountId", accountId)
        put("evidenceId", evidenceId)
        previousCodes?.let { put("previousCodes", JsonArray(it.map(::JsonPrimitive))) }
        if (appleBuild.isNotBlank()) put("appleBuild", appleBuild)
        if (appleDestination.isNotBlank()) put("appleDestination", appleDestination)
        if (galaxyBinary.isNotBlank()) put("galaxyBinary", galaxyBinary)
    }
}

internal val providerId = Regex("[A-Za-z0-9_-]{1,150}")

internal fun storeTrack(store: String, channel: String, closed: String = ""): String {
    if (store == "GOOGLE_PLAY" && channel == "closed") {
        demand(closed.matches(Regex("[A-Za-z0-9_-]{1,80}")) &&
            closed.lowercase() !in setOf("beta","production","qa","internal","open","closed"),
            422, "TRACK_NAME", "Enter the custom closed testing track ID from Play Console.")
        return closed
    }
    demand(closed.isEmpty(), 422, "TRACK_NAME", "Only closed testing on Play accepts a custom track ID.")
    return if (store == "GOOGLE_PLAY") when (channel) {
        "open" -> "beta"
        "internal" -> "qa"
        else -> channel
    } else channel
}

internal class Publishing(
    private val root: Path? = System.getenv("MOBIMARKT_PUBLISH_DIR")?.takeIf(String::isNotBlank)?.let(Path::of),
    private val enabled: Set<String> = System.getenv("MOBIMARKT_PUBLISH_STORES").orEmpty().split(',').map(String::trim).toSet()
) {
    fun permit(workspace: JsonObject, target: JsonObject, snapshot: String): PublishPermit? {
        val store = target.text("store")
        val channel = target.text("track")
        if (workspace.flag("demo") || root == null || store !in enabled) return null
        if (store !in setOf("GOOGLE_PLAY","APPLE_APP_STORE","SAMSUNG_GALAXY") ||
            store == "SAMSUNG_GALAXY" && channel != "production") return null
        val path = root.resolve(checkedUuid(workspace.text("id")).toString()).resolve(store)
            .resolve(checkedUuid(target.text("id")).toString() + ".json")
        return runCatching {
            if (!Files.isRegularFile(path) || Files.size(path) !in 1..32768) return null
            val permit = codec.decodeFromString<PublishPermit>(Files.readString(path))
            val levels = if (channel == "production") setOf("PRODUCTION_READY") else setOf("VERIFIED_TEST","PRODUCTION_READY")
            with(permit) {
                require(snapshotHash == snapshot && connectorStatus in levels && accountStatus in levels)
                require(accountId.matches(providerId) && evidenceId.matches(providerId))
                require(Instant.parse(expiresAt).isAfter(Instant.now()))
                require(accessToken.length in 1..16384 && accessToken.all { it.code in 33..126 })
                when (store) {
                    "GOOGLE_PLAY" -> require(previousCodes != null && previousCodes.size <= 1 &&
                        previousCodes.all { it.matches(Regex("[1-9][0-9]{0,9}")) })
                    "APPLE_APP_STORE" -> require(appleBuild.matches(providerId) && appleDestination.matches(providerId))
                    "SAMSUNG_GALAXY" -> require(galaxyBinary.matches(providerId))
                }
            }
            permit
        }.getOrNull()
    }
}

internal fun publishingSteps(store: String, channel: String) = when (store) {
    "GOOGLE_PLAY" -> listOf("Open an edit, check the track baseline and upload the inspected build.",
        "Set the selected track to completed with release notes, validate and commit the edit.")
    "APPLE_APP_STORE" -> if (channel == "production")
        listOf("Check the processed build and the single iOS version in the prepared review submission.",
            "Submit that version for App Review. Release timing stays in App Store Connect.")
        else listOf("Check the processed build, app and TestFlight group.", "Assign the build to that group. Beta review may still be required.")
    "SAMSUNG_GALAXY" -> listOf("Check the prepared Seller Portal binary and registration state.", "Submit the app for Galaxy Store review.")
    else -> emptyList()
}

internal fun manualSteps(store: String) = when (store) {
    "GOOGLE_PLAY" -> "Create the app in Play Console, complete declarations and copy the Android package name."
    "APPLE_APP_STORE" -> "Choose New App, select this registered bundle ID and copy the numeric Apple ID. Upload with Xcode or Transporter."
    "SAMSUNG_GALAXY" -> "Confirm commercial seller status, register the binary in Seller Portal and copy the 12-digit content ID."
    "HUAWEI_APPGALLERY" -> "Create the app in AppGallery Connect, bind its package name, complete content rating and copy the app ID."
    "XIAOMI_GETAPPS" -> "Confirm China or international GetApps access, register this package in the matching portal and copy the app ID."
    "OPPO_APP_MARKET" -> "Confirm regional enterprise or partner eligibility, create the app in OPPO App Market and copy its app ID."
    "VIVO_APP_STORE" -> "Confirm your region and developer rights, register the package in the vivo portal and copy the app ID."
    "HONOR_APP_MARKET" -> "Confirm access for your region, create the app in the HONOR console and copy its app ID."
    else -> error("Unknown store")
}
