package com.mobimarkt.backend

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.http.content.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable private data class WorkspaceName(val name:String)
@Serializable private data class AccountConnection(val store:String,val label:String)
@Serializable private data class TokenRequest(val projectId:String,val label:String,val scopes:List<String>)

internal fun Route.consoleRoutes(settings:Settings,data:ConsoleData,media:ConsoleMedia,ai:ConsoleAi,billing:ConsoleBilling){
    val secured=settings.origin.startsWith("https://")
    fun ApplicationCall.sessionCookie(value:String,seconds:Int=43200,name:String="mobimarkt_session"){
        response.cookies.append(Cookie(name,value,maxAge=seconds,path="/",secure=secured,httpOnly=true,extensions=mapOf("SameSite" to "Lax")))
    }
    post("/auth/start"){
        call.safe {
            demand(call.request.contentType().withoutParameters() == ContentType.Application.FormUrlEncoded,
                415,"CONTENT_TYPE","Use the sign-in form.")
            val fields = parseQueryString(call.receiveChannel().limited(8192).toString(Charsets.UTF_8))
            val (state,url) = try {
                withContext(Dispatchers.IO) {
                    data.auth.begin(call.request.headers[HttpHeaders.Origin], fields["continue"].orEmpty(),
                        fields["action"].orEmpty(), call.request.local.remoteAddress, fields["email"].orEmpty().trim(),
                        fields["accountType"].orEmpty(), fields["fullName"].orEmpty(), fields["company"].orEmpty())
                }
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                val reason = when (failure) {
                    is Problem -> when (failure.status) {
                        422 -> "profile"
                        429 -> "limit"
                        502,503 -> "unavailable"
                        else -> throw failure
                    }
                    is java.io.IOException -> "unavailable"
                    else -> throw failure
                }
                val screen = if (fields["action"] == "register") "/register" else "/sign-in"
                val next = if (fields["continue"] == "/mobile/connect") "&continue=mobile" else ""
                call.response.header(HttpHeaders.Location, "$screen?notice=$reason$next")
                call.respond(HttpStatusCode.SeeOther)
                return@safe
            }
            call.sessionCookie(state,600,"mobimarkt_oidc")
            // End the cross-origin form navigation here. Only this document navigates to the trusted issuer.
            val target = url.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
            call.response.header("Referrer-Policy","no-referrer")
            call.response.header("Content-Security-Policy","default-src 'none'; frame-ancestors 'none'; base-uri 'none'")
            call.respondText("""<!doctype html><html><head><meta charset="utf-8"><title>Mobimarkt Console</title>
                <meta http-equiv="refresh" content="0;url=$target"></head>
                <body><a href="$target">Continue to Mobimarkt Console</a></body></html>""", ContentType.Text.Html)
        }
    }
    get("/auth/callback"){
        call.safe{
            call.response.header("Referrer-Policy","no-referrer")
            call.sessionCookie("",0,"mobimarkt_oidc")
            try {
                val (token,next)=withContext(Dispatchers.IO){data.auth.callback(call.request.queryParameters["state"],call.request.cookies["mobimarkt_oidc"],call.request.queryParameters["code"])}
                call.sessionCookie(token)
                call.respondRedirect(next)
            } catch (_:java.io.IOException) {
                call.respondRedirect("/sign-in?notice=unavailable")
            } catch (_:java.text.ParseException) {
                call.respondRedirect("/sign-in?notice=retry")
            } catch (error:Problem) {
                val reason = when(error.code) {
                    "REGISTERED" -> "registered"
                    "MFA_REQUIRED" -> "mfa"
                    "EMAIL_REQUIRED" -> "email"
                    "PROFILE_MISMATCH" -> "mismatch"
                    else -> "retry"
                }
                val next = if ((error as? LoginNotice)?.mobile == true) "&continue=mobile" else ""
                call.respondRedirect("/sign-in?notice=$reason$next")
            }
        }
    }
    post("/auth/logout"){
        call.safe{
            call.checkBrowserOrigin(settings)
            withContext(Dispatchers.IO){data.auth.logout(call.request.cookies["mobimarkt_session"])}
            call.sessionCookie("",0);call.response.header(HttpHeaders.Location,"/");call.respond(HttpStatusCode.SeeOther)
        }
    }
    route("/api/console"){
        get("/session"){
            call.safe{
                val country=System.getenv("MOBIMARKT_COUNTRY_HEADER")?.let{call.request.headers[it]?.takeIf{code->code.matches(Regex("[A-Z]{2}"))}}
                call.respond(withContext(Dispatchers.IO){data.session(call.request.cookies["mobimarkt_session"],country)})
            }
        }
        get("/pricing"){
            call.safe{call.respond(billing.pricing(null))}
        }
        get("/media-catalog"){
            call.safe{call.respond(mediaCatalog)}
        }
        post("/workspaces"){
            call.safe{
                call.checkBrowserOrigin(settings);val body=call.strictBody<WorkspaceName>()
                call.respond(HttpStatusCode.Created,withContext(Dispatchers.IO){data.newWorkspace(call.request.cookies["mobimarkt_session"],body.name)})
            }
        }
        route("/workspaces/{org}"){
            get {call.safe{call.respond(withContext(Dispatchers.IO){data.workspace(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty())})}}
            post("/connections"){
                call.safe{
                    call.checkBrowserOrigin(settings);val body=call.strictBody<AccountConnection>()
                    call.respond(withContext(Dispatchers.IO){data.connection(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),body.store,body.label)})
                }
            }
            post("/inventory/play-tracks") {
                call.safe {
                    call.checkBrowserOrigin(settings)
                    val input = call.strictBody<PlayTrackQuery>()
                    withContext(Dispatchers.IO) {
                        data.refreshTracks(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),input)
                    }
                    call.respond(mapOf("status" to "refreshed"))
                }
            }
            post("/inventory/project") {
                call.safe {
                    call.checkBrowserOrigin(settings)
                    val input = call.strictBody<InventorySelection>()
                    call.respond(withContext(Dispatchers.IO) {
                        data.inventoryProject(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),input)
                    })
                }
            }
            post("/inventory/{store}/refresh") {
                call.safe {
                    call.checkBrowserOrigin(settings)
                    call.respond(withContext(Dispatchers.IO) {
                        data.importInventory(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),
                            call.parameters["store"].orEmpty(),null)
                    })
                }
            }
            put("/inventory/{store}") {
                call.safe {
                    call.checkBrowserOrigin(settings)
                    val input = call.strictBody<StoreImport>()
                    call.respond(withContext(Dispatchers.IO) {
                        data.importInventory(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),
                            call.parameters["store"].orEmpty(),input)
                    })
                }
            }
            get("/ai"){
                call.safe{call.respond(withContext(Dispatchers.IO){ai.keys(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty())})}
            }
            put("/ai/{provider}"){
                call.safe{
                    call.checkBrowserOrigin(settings);val input=call.strictBody<AiKeyEdit>()
                    withContext(Dispatchers.IO){ai.saveKey(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),call.parameters["provider"].orEmpty(),input)}
                    call.respond(mapOf("status" to "saved"))
                }
            }
            delete("/ai/{provider}"){
                call.safe{
                    call.checkBrowserOrigin(settings);withContext(Dispatchers.IO){ai.deleteKey(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),call.parameters["provider"].orEmpty())}
                    call.respond(mapOf("status" to "revoked"))
                }
            }
            post("/ai/claude/refine"){
                call.safe{
                    call.checkBrowserOrigin(settings);val input=call.strictBody<RefinePrompt>()
                    call.respond(mapOf("prompt" to withContext(Dispatchers.IO){ai.refine(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),input)}))
                }
            }
            put("/projects/{id}/planner") {
                call.safe {
                    call.checkBrowserOrigin(settings)
                    val plan = call.strictBody<com.mobimarkt.contracts.PublishingPlan>()
                    call.respond(withContext(Dispatchers.IO) {
                        data.savePlanner(call.request.cookies["mobimarkt_session"], call.parameters["org"].orEmpty(),
                            checkedUuid(call.parameters["id"]), plan)
                    })
                }
            }
            post("/projects/{id}/files"){
                call.safe{
                    val authorization=call.request.headers[HttpHeaders.Authorization]
                    if(authorization==null)call.checkBrowserOrigin(settings)
                    val fileName=call.request.queryParameters["name"].orEmpty()
                    val channel=call.receiveChannel()
                    val result=withContext(Dispatchers.IO){media.upload(call.request.cookies["mobimarkt_session"],authorization,call.parameters["org"].orEmpty(),checkedUuid(call.parameters["id"]),fileName,channel)}
                    call.respond(HttpStatusCode.Created,result)
                }
            }
            get("/files/{id}/content"){
                call.safe{
                    val (record,body)=withContext(Dispatchers.IO){media.file(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),checkedUuid(call.parameters["id"]))}
                    val type=ContentType.parse(record.text("media"))
                    call.response.header(HttpHeaders.ContentDisposition,if(record.text("kind")=="asset")"inline" else "attachment")
                    call.respondOutputStream(type){withContext(Dispatchers.IO){body.use{it.copyTo(this@respondOutputStream)}}}
                }
            }
            post("/projects/{id}/screenshot-drafts"){
                call.safe{
                    call.checkBrowserOrigin(settings);val input=call.strictBody<DraftImage>()
                    val result=withContext(Dispatchers.IO){ai.generate(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),
                        checkedUuid(call.parameters["id"]),call.request.headers["Idempotency-Key"].orEmpty(),input)}
                    call.respond(HttpStatusCode.Created,result)
                }
            }
            post("/projects/{id}/screenshot-review"){
                call.safe{
                    call.checkBrowserOrigin(settings);val input=call.strictBody<ReviewImage>()
                    call.respond(withContext(Dispatchers.IO){ai.review(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),checkedUuid(call.parameters["id"]),input)})
                }
            }
            get("/billing"){
                call.safe{call.respond(withContext(Dispatchers.IO){billing.account(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty())})}
            }
            post("/automation"){
                call.safe{
                    call.checkBrowserOrigin(settings);val input=call.strictBody<TokenRequest>()
                    call.respond(HttpStatusCode.Created,withContext(Dispatchers.IO){data.issueToken(call.request.cookies["mobimarkt_session"],
                        call.parameters["org"].orEmpty(),checkedUuid(input.projectId),input.label,input.scopes)})
                }
            }
            delete("/automation/{id}"){
                call.safe{
                    call.checkBrowserOrigin(settings)
                    withContext(Dispatchers.IO){data.revokeToken(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),checkedUuid(call.parameters["id"]))}
                    call.respond(mapOf("status" to "revoked"))
                }
            }
            post("/billing/checkout"){
                call.safe{
                    call.checkBrowserOrigin(settings);val input=call.strictBody<CheckoutInput>()
                    call.respond(mapOf("url" to withContext(Dispatchers.IO){billing.checkout(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),input)}))
                }
            }
            post("/billing/portal"){
                call.safe{
                    call.checkBrowserOrigin(settings)
                    call.respond(mapOf("url" to withContext(Dispatchers.IO){billing.portal(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty())}))
                }
            }
            get("/releases/{id}/report"){
                call.safe{
                    val release=withContext(Dispatchers.IO){data.access(call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty()){_,org,_->
                        val item=org.find("releases",checkedUuid(call.parameters["id"]))
                        buildJsonObject{put("workspace",org.text("name"));put("demo",org.flag("demo"));put("release",item)}
                    }}
                    call.response.header(HttpHeaders.ContentDisposition,"attachment; filename=mobimarkt-release.json")
                    call.respond(release)
                }
            }
        }
    }
    route("/api/v1/organizations/{org}"){
        get("/projects"){
            call.safe{
                call.respond(withContext(Dispatchers.IO){data.automation(call.request.headers[HttpHeaders.Authorization],call.parameters["org"].orEmpty()){workspace,project->
                    workspace.arr("projects").filter{it.text("id")==project}
                }})
            }
        }
        get("/projects/{id}/builds"){
            call.safe{
                call.respond(withContext(Dispatchers.IO){data.automation(call.request.headers[HttpHeaders.Authorization],call.parameters["org"].orEmpty()){workspace,project->
                    demand(project==call.parameters["id"],404,"NOT_FOUND","The project was not found.")
                    workspace.arr("files").filter{it.text("projectId")==project&&it.text("kind")=="build"}
                }})
            }
        }
        get("/releases/{id}"){
            call.safe{
                call.respond(withContext(Dispatchers.IO){data.automation(call.request.headers[HttpHeaders.Authorization],call.parameters["org"].orEmpty()){workspace,project->
                    val item=workspace.find("releases",checkedUuid(call.parameters["id"]))
                    demand(item.text("projectId")==project,404,"NOT_FOUND","The release was not found.")
                    item
                }})
            }
        }
    }
    post("/api/webhooks/stripe"){
        call.safe{
            val bytes=call.receiveChannel().limited(512*1024)
            withContext(Dispatchers.IO){billing.event(bytes,call.request.headers["Stripe-Signature"])}
            call.respond(mapOf("received" to true))
        }
    }
}

internal suspend fun ByteReadChannel.limited(max:Int):ByteArray{
    val bytes=ByteArray(8192)
    val output=ByteArrayOutputStream()
    while(true){
        val n=readAvailable(bytes,0,bytes.size)
        if(n<0)break
        demand(output.size()+n<=max,413,"BODY_TOO_LARGE","The request exceeds the allowed size.")
        output.write(bytes,0,n)
    }
    return output.toByteArray()
}

internal val consoleEntryFiles = listOf("index.html", "mobimarkt.js", "platform.css")

internal fun Route.consoleWeb(root: Path){
    val index=root.resolve("index.html")
    suspend fun ApplicationCall.shell(){
        if(!Files.isRegularFile(index))respond(HttpStatusCode.ServiceUnavailable,"Mobimarkt web distribution has not been built.")
        else {
            response.headers.append("Content-Security-Policy","default-src 'self'; script-src 'self'; frame-src 'none'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'")
            response.headers.append(HttpHeaders.CacheControl,"no-store")
            response.headers.append("X-Content-Type-Options","nosniff")
            response.headers.append("Referrer-Policy","strict-origin-when-cross-origin")
            respondFile(index.toFile())
        }
    }
    get("/"){call.shell()}
    listOf("/about","/pricing","/mobile","/mobile/connect","/docs","/status","/sign-in","/register","/workspace").forEach{path->get(path){call.shell()}}
    get("/w/{rest...}"){call.shell()}
    staticFiles("/brand",root.resolve("brand").toFile())
    for(file in consoleEntryFiles.drop(1) + listOf("style.css","favicon.ico")){
        get("/$file"){
            val asset=root.resolve(file)
            if(Files.isRegularFile(asset))call.respondFile(asset.toFile()) else call.respond(HttpStatusCode.NotFound)
        }
    }
}
