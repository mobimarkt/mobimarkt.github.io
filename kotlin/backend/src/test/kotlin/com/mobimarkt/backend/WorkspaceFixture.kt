package com.mobimarkt.backend

import com.mobimarkt.contracts.StoreCatalog
import java.util.UUID
import kotlinx.serialization.json.*

// Synthetic workspaces exist only in the PostgreSQL test harness. There is no HTTP login for them.
internal fun Pg.fixture() = transaction { db ->
    val subject = "demo:" + UUID.randomUUID()
    val token = opaque()
    val workspace = seed(db, subject, "Test operator", true, "Studio Workspace")
    val projectId = UUID.randomUUID().toString()
    val project=buildJsonObject{
        put("id",projectId);put("name","Studio Notes");put("android","com.mobimarkt.studionotes");put("ios","com.mobimarkt.studionotes")
        put("revision",1);put("locale","en-US")
        put("listing", buildJsonObject { put("en-US",buildJsonObject {
            put("title","Studio Notes");put("summary","A calmer place for your ideas.");put("description","Capture ideas and organize your notes.")
            put("subtitle","");put("keywords","");put("notes","Improved offline sync.");put("support","");put("privacy","")
        }) })
        put("overrides",JsonObject(emptyMap()))
        put("storeApps", buildJsonObject {StoreCatalog.forEach{put(it.id,"fixture-"+it.id.lowercase())}})
    }
    val files=listOf("AAB","APK","IPA").map{format->
        buildJsonObject{put("id",UUID.randomUUID().toString());put("projectId",projectId);put("name","studio-notes."+format.lowercase())
            put("kind","build");put("format",format);put("bytes",450000);put("sha256",digest("fixture:"+format))
            put("media","application/zip");put("inspection","DEMO_FIXTURE");put("identifier","com.mobimarkt.studionotes");put("versionCode","25");put("createdAt",now())
        }
    }
    db.saveWorkspace(workspace.with(
        "projects" to JsonArray(listOf(project)), "files" to JsonArray(files),
        "connections" to JsonArray(StoreCatalog.map { store -> buildJsonObject {
            put("store", store.id); put("label", store.name + " fixture"); put("state", "DEMO"); put("updatedAt", now())
        } })
    ))
    db.execute("""INSERT INTO sessions(token_hash,subject,name,email,demo,expires)
        VALUES (?,?,'Test operator','',true,now()+interval '1 hour')""", digest(token), subject)
    token to workspace.text("slug")
}
