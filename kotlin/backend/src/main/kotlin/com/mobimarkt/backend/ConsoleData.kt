package com.mobimarkt.backend

import com.mobimarkt.contracts.StoreCatalog
import com.mobimarkt.contracts.PublishingPlan
import java.sql.Connection
import java.util.UUID
import kotlinx.serialization.json.*

internal class ConsoleData(val pg: Pg, private val settings: Settings, val auth: ConsoleAuth) {
    fun session(cookie:String?,country:String?) = pg.transaction { db ->
        val session=db.browserOrNull(cookie,settings)
        buildJsonObject {
            put("demoAvailable",settings.demo)
            put("oidcAvailable",auth.enabled)
            if (auth.enabled) put("loginOrigin", auth.loginOrigin)
            if(country!=null)put("currency",com.mobimarkt.contracts.marketCurrency(country))
            if(session!=null) {
                put("name",session.name)
                put("demo",session.demo)
                if (!session.demo) {
                    put("email", session.email)
                    db.query("SELECT profile FROM console_accounts WHERE subject=? AND profile IS NOT NULL",
                        session.subject) { it.json("profile") }.firstOrNull()?.let { put("profile", it) }
                    put("home", db.query("""SELECT slug FROM console_accounts a JOIN workspaces w ON w.id=a.home
                        WHERE a.subject=?""", session.subject) { it.getString("slug") }.firstOrNull().orEmpty())
                }
                val records=db.query("""SELECT data FROM workspaces WHERE (data->>'demo')::boolean=? AND EXISTS (
                    SELECT 1 FROM jsonb_array_elements(data->'members') member WHERE member->>'subject'=?) ORDER BY slug LIMIT 50""",
                    session.demo,session.subject){it.json()}
                put("workspaces",JsonArray(records.map{ JsonObject(it.filterKeys{key->key in listOf("id","slug","name")}) }))
            } else put("workspaces",JsonArray(emptyList()))
        }
    }

    fun workspace(cookie:String?,slug:String)=access(cookie,slug){db,workspace,member->
        val audit=if(member.role in setOf("OWNER","ADMIN","RELEASE_MANAGER","AUDITOR"))
            db.query("SELECT data FROM audit_events WHERE org_id=? ORDER BY sequence DESC LIMIT 80",checkedUuid(workspace.text("id"))){it.json()}
            else emptyList()
        val clients=if(member.role in setOf("OWNER","ADMIN"))workspace.arr("apiClients").map{it.with("hash" to null,"by" to null)} else emptyList()
        val reader = StoreReader()
        val apiStores = if (member.demo || member.role !in setOf("OWNER","ADMIN")) emptyList() else
            workspace.arr("connections").map { it.text("store") }.filter { reader.configured(checkedUuid(workspace.text("id")),it) }
        val canReadTracks = !member.demo && member.role in setOf("OWNER","ADMIN") && reader.playTracksConfigured(checkedUuid(workspace.text("id")))
        workspace.with("playTracksAvailable" to JsonPrimitive(canReadTracks), "inventoryReaders" to JsonArray(apiStores.map(::JsonPrimitive)), "currentRole" to JsonPrimitive(member.role),"apiClients" to JsonArray(clients),"invites" to JsonArray(emptyList()),
            "members" to JsonArray(workspace.arr("members").map{it.with("subject" to null)}),"audit" to JsonArray(audit))
    }

    fun <T> access(cookie:String?,slug:String,scope:String="read",lock:Boolean=false, block:(Connection,JsonObject,Member)->T):T=
        pg.transaction { db ->
            val user=db.browser(cookie,settings)
            val workspace=db.workspace(slug,lock)
            val actor=workspace.member(user.subject,user.demo,"web:"+user.subject,user.name)
            demand(scope in actor.scopes,403,"FORBIDDEN","This workspace role cannot perform the action.")
            block(db,workspace,actor)
        }

    fun newWorkspace(cookie:String?,name:String)=pg.transaction { db ->
        val browser=db.browser(cookie,settings)
        demand(name.trim().length in 1..100&&name.none(Char::isISOControl),422,"INVALID_NAME","Enter a workspace name.")
        db.limits("create-workspace:"+browser.subject,10,3600)
        seed(db,browser.subject,browser.name,browser.demo,name.trim(),false)
    }

    fun demo(cookie:String?,peer:String):Pair<String,String> {
        demand(settings.demo,404,"DEMO_DISABLED","Demo is disabled.")
        val browser=pg.transaction{db->db.browserOrNull(cookie,settings)}
        if(browser?.demo==true) {
            val workspace=pg.transaction{ db->db.query("""SELECT data FROM workspaces WHERE (data->>'demo')::boolean
               AND EXISTS (SELECT 1 FROM jsonb_array_elements(data->'members') m WHERE m->>'subject'=?) LIMIT 1""",browser.subject){it.json()}.firstOrNull()}
            if(workspace!=null)return cookie!! to workspace.text("slug")
        }
        val subject="demo:"+UUID.randomUUID()
        val workspace=pg.transaction{ db->
            db.limits("demo-console:$peer",30,60)
            seed(db,subject,"Demo operator",true,"Studio Workspace",true)
        }
        return auth.demoSession(subject) to workspace.text("slug")
    }

    fun savePlanner(cookie: String?, slug: String, project: UUID, plan: PublishingPlan) =
        access(cookie, slug, "metadata", lock = true) { db, workspace, actor ->
            workspace.find("projects", project)
            db.limits("planner:${actor.grantId}", 120, 60)
            val plans = workspace.obj("planners")
            val key = project.toString()
            demand(plan.revision == plans.obj(key).number("revision"), 409, "STALE_PLAN",
                "The plan changed in another session. Reload before editing.")
            demand(plan.valid(), 422, "INVALID_PLAN", "Check the store, version and task fields.")
            val saved = plan.copy(revision = plan.revision + 1)
            db.saveWorkspace(workspace.with("planners" to plans.with(key to codec.encodeToJsonElement(saved))))
            db.audit(workspace, actor.name, "publishing.plan_updated", key)
            saved
        }

    fun connection(cookie:String?,slug:String,store:String,label:String)=access(cookie,slug,lock=true){db,workspace,actor->
        demand(actor.role in setOf("OWNER","ADMIN"),403,"FORBIDDEN","A workspace administrator is required.")
        val capability=StoreCatalog.find{it.id==store}?:throw Problem(422,"INVALID_STORE","Select an available store.")
        demand(label.trim().length in 1..100,422,"INVALID_LABEL","Enter an account label.")
        val record=buildJsonObject{
            put("store",store);put("label",label.trim());put("region","Account-specific");put("state",if(actor.demo)"DEMO" else "MANUAL");put("updatedAt",now())
        }
        val prior = workspace.arr("connections").find { it.text("store") == store }
        val inventory = workspace.obj("inventory")
        db.saveWorkspace(workspace.with("connections" to JsonArray(workspace.arr("connections").filter{it.text("store")!=store}+record),
            "playReports" to if (store == "GOOGLE_PLAY" && prior?.text("label") != label.trim()) null else workspace["playReports"],
            "inventory" to if (prior?.text("label") == label.trim()) inventory else inventory.with(store to null)))
        db.audit(workspace,actor.name,"connection.recorded",capability.id)
        record
    }

    fun issueToken(cookie:String?,slug:String,projectId:UUID,label:String,scopes:List<String>)=access(cookie,slug,lock=true){db,org,actor->
        demand(actor.role in setOf("OWNER","ADMIN")&&label.trim().length in 1..80&&scopes.isNotEmpty()&&scopes.distinct().size==scopes.size&&
            scopes.all{it in listOf("read","draft","submit")}&&("submit" !in scopes||"submit" in actor.scopes),
            403,"TOKEN_SCOPE","This session cannot issue those automation scopes.")
        org.find("projects",projectId)
        val token="md_"+org.text("id")+"."+opaque()
        val id=UUID.randomUUID().toString()
        val expires=java.time.Instant.now().plusSeconds(30*86400).toString()
        val client=buildJsonObject{
            put("id",id);put("label",label.trim());put("projectId",projectId.toString());put("by",actor.subject)
            put("scopes",JsonArray(scopes.map(::JsonPrimitive)));put("suffix",token.takeLast(6));put("hash",digest(token));put("expiresAt",expires)
        }
        db.saveWorkspace(org.with("apiClients" to JsonArray(org.arr("apiClients")+client)))
        db.audit(org,actor.name,"automation.token_created",id)
        buildJsonObject{put("id",id);put("token",token);put("expiresAt",expires)}
    }

    fun revokeToken(cookie:String?,slug:String,id:UUID)=access(cookie,slug,lock=true){db,org,actor->
        demand(actor.role in setOf("OWNER","ADMIN"),403,"FORBIDDEN","Automation token management requires an administrator.")
        org.find("apiClients",id)
        db.saveWorkspace(org.with("apiClients" to JsonArray(org.arr("apiClients").filterNot{it.text("id")==id.toString()})))
        db.audit(org,actor.name,"automation.token_revoked",id.toString())
    }

    fun <T> automation(authorization:String?,slug:String,run:(JsonObject,String)->T):T=pg.transaction{db->
        val raw=authorization?.takeIf{it.startsWith("Bearer ")}?.substring(7).orEmpty()
        demand(Regex("^md_[0-9a-f-]{36}\\.[A-Za-z0-9_-]{43}$").matches(raw),401,"UNAUTHENTICATED","A scoped automation token is required.")
        val org=db.workspace(slug)
        val client=org.arr("apiClients").find{it.text("hash")==digest(raw)&&java.time.Instant.parse(it.text("expiresAt")).isAfter(java.time.Instant.now())}
            ?:throw Problem(401,"UNAUTHENTICATED","The automation token expired or was revoked.")
        org.member(client.text("by"),org.flag("demo"),client.text("id"),"")
        val scopes=(client["scopes"] as? JsonArray)?.map{it.jsonPrimitive.content}.orEmpty()
        demand((!org.flag("demo")||settings.demo)&&"read" in scopes,403,"TOKEN_SCOPE","The credential cannot read this workspace.")
        db.limits("automation:"+client.text("id"),240,60)
        run(org,client.text("projectId"))
    }

    fun <T> uploadAccess(cookie:String?,authorization:String?,slug:String,projectId:UUID,lock:Boolean=false,
        run:(Connection,JsonObject,Member)->T):T {
        if(authorization==null)return access(cookie,slug,"metadata",lock,run)
        return pg.transaction{db->
            val raw=authorization.removePrefix("Bearer ")
            demand(Regex("^md_[0-9a-f-]{36}\\.[A-Za-z0-9_-]{43}$").matches(raw),401,"UNAUTHENTICATED","Use a valid workspace token.")
            val org=db.workspace(slug,lock)
            val client=org.arr("apiClients").find{it.text("hash")==digest(raw)&&java.time.Instant.parse(it.text("expiresAt")).isAfter(java.time.Instant.now())}
                ?:throw Problem(401,"UNAUTHENTICATED","The automation token expired or was revoked.")
            val actor=org.member(client.text("by"),org.flag("demo"),client.text("id"),"Automation · "+client.text("label"))
            val scopes=(client["scopes"] as? JsonArray)?.map{it.jsonPrimitive.content}.orEmpty()
            demand((!org.flag("demo")||settings.demo)&&"draft" in scopes&&"metadata" in actor.scopes&&client.text("projectId")==projectId.toString(),
                403,"TOKEN_SCOPE","The credential cannot upload files to this project.")
            run(db,org,actor)
        }
    }
}

internal fun Connection.personalWorkspace(subject: String, actor: String, profile: JsonObject? = null): String {
    // Serialize parallel callbacks for one issuer/subject. Email is never an account key.
    query("SELECT pg_advisory_xact_lock(hashtextextended(?, 1))", subject) { true }
    val existing = query("""UPDATE console_accounts AS account SET last_sign_in=now()
        FROM workspaces w WHERE account.subject=? AND account.home=w.id RETURNING w.slug""", subject) {
        it.getString("slug")
    }.singleOrNull()
    if (existing != null) return existing
    val workspace = seed(this, subject, actor, false, profile?.text("company").orEmpty().ifBlank { "Personal workspace" }, false)
    execute("INSERT INTO console_accounts(subject,home,profile) VALUES (?,?,?::jsonb)", subject, checkedUuid(workspace.text("id")), profile?.toString())
    return workspace.text("slug")
}

private fun seed(db:Connection,subject:String,actor:String,demo:Boolean,name:String,fixture:Boolean):JsonObject{
    val id=UUID.randomUUID()
    val slug=name.lowercase().replace(Regex("[^a-z0-9]+"),"-").trim('-').take(40).ifEmpty{"workspace"}+"-"+id.toString().take(8)
    val projectId=UUID.randomUUID().toString()
    val members=buildJsonObject{put("subject",subject);put("name",actor);put("role","OWNER")}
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
    val result=buildJsonObject{
        put("id",id.toString());put("slug",slug);put("name",name);put("demo",demo);put("language","en");put("timezone","UTC");put("separateApproval",false)
        put("members",JsonArray(listOf(members)))
        for(key in listOf("invites","assignments","releases","apiClients"))put(key,JsonArray(emptyList()))
        put("projects",JsonArray(if(fixture)listOf(project)else emptyList()))
        put("files",JsonArray(if(fixture)files else emptyList()))
        put("connections",JsonArray(if(fixture)StoreCatalog.map{store-> buildJsonObject{
            put("store",store.id);put("label",store.name+" fixture");put("region","Demo");put("state","DEMO");put("updatedAt",now())
        }}else emptyList()))
    }
    db.execute("INSERT INTO workspaces VALUES (?,?,?::jsonb)",id,slug,result.toString())
    db.audit(result,actor,"workspace.created",id.toString())
    return result
}
