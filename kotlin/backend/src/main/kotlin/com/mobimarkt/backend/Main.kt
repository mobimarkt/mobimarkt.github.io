package com.mobimarkt.backend

import com.mobimarkt.contracts.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.utils.io.*
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.sql.SQLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

fun main() {
    val settings = Settings.environment()
    val pg = Pg(settings)
    pg.migrate()
    Runtime.getRuntime().addShutdownHook(Thread { pg.close() })
    val tlsFile = System.getenv("MOBIMARKT_TLS_KEYSTORE")?.takeIf(String::isNotBlank)?.let(Path::of)
    embeddedServer(Netty, configure = {
        if (tlsFile == null) {
            connector {
                host = settings.host
                port = settings.port
            }
        } else {
            require(settings.origin.startsWith("https://")) { "Direct TLS requires an HTTPS MOBIMARKT_ORIGIN." }
            val password = requireNotNull(System.getenv("MOBIMARKT_TLS_KEYSTORE_PASSWORD")) {
                "MOBIMARKT_TLS_KEYSTORE_PASSWORD is required with MOBIMARKT_TLS_KEYSTORE."
            }
            val alias = System.getenv("MOBIMARKT_TLS_KEY_ALIAS") ?: "localhost"
            val keyStore = KeyStore.getInstance("PKCS12")
            Files.newInputStream(tlsFile).use { keyStore.load(it, password.toCharArray()) }
            require(keyStore.isKeyEntry(alias)) { "The TLS key alias must identify a private key." }
            sslConnector(keyStore, alias, { password.toCharArray() }, { password.toCharArray() }) {
                host = settings.host
                port = settings.port
                keyStorePath = tlsFile.toFile()
            }
        }
    }) {
        mobimarkt(settings, MobileService(pg, settings), WebReleases(pg, settings), WebProjects(pg, settings), pg)
    }.start(wait = true)
}

internal fun Application.mobimarkt(settings: Settings, service: MobileService, web: WebReleases, projects: WebProjects, pg: Pg,
                                  auth: ConsoleAuth = ConsoleAuth(pg, settings)) {
    install(ContentNegotiation) { json(codec) }
    val data=ConsoleData(pg,settings,auth)
    val objects=ObjectStore()
    val worker=ConsoleWorker(pg, settings.demo)
    launch(Dispatchers.IO) {
        while(isActive) {
            runCatching { worker.cycle() }.onFailure { applicationLog(it) }
            delay(1100)
        }
    }
    routing {
        consoleRoutes(settings,data,ConsoleMedia(data,objects),ConsoleAi(data,objects),ConsoleBilling(data,settings))
        consoleWeb(settings.webRoot)
        post("/api/v1/organizations/{org}/releases/{id}/targets/{target}/{action}"){
            call.safe{
                call.checkBrowserOrigin(settings)
                val result=withContext(Dispatchers.IO){worker.action(data,call.request.cookies["mobimarkt_session"],call.parameters["org"].orEmpty(),
                    checkedUuid(call.parameters["id"]),checkedUuid(call.parameters["target"]),call.parameters["action"].orEmpty())}
                call.respond(result)
            }
        }
        get("/healthz") {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(MobileHealth("ok", "mobimarkt-ktor", settings.demo))
        }
        get("/readyz") {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            val ready = withContext(Dispatchers.IO) {
                consoleEntryFiles.all { file ->
                    val path = settings.webRoot.resolve(file)
                    Files.isRegularFile(path) && Files.isReadable(path)
                } && pg.isReady()
            }
            val status = if (ready) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable
            call.respond(status, MobileHealth(if (ready) "ok" else "unavailable", "mobimarkt-ktor", settings.demo))
        }
        route("/api/mobile/v1") {
            get("/health") { call.respond(MobileHealth("ok", "mobimarkt-ktor", settings.demo)) }
            post("/pair/start") {
                call.safe {
                    val input = call.strictBody<PairStart>()
                    call.respond(HttpStatusCode.Created, withContext(Dispatchers.IO) { service.start(call.request.local.remoteAddress, input) })
                }
            }
            post("/pair/poll") {
                call.safe {
                    val input = call.strictBody<PairPoll>()
                    call.respond(withContext(Dispatchers.IO) { service.poll(call.request.local.remoteAddress, input) })
                }
            }
            post("/pair/confirm") {
                call.safe {
                    call.checkBrowserOrigin(settings)
                    val input = call.strictBody<PairConfirm>()
                    withContext(Dispatchers.IO) {
                        service.confirm(call.request.cookies["mobimarkt_session"], call.request.local.remoteAddress, input)
                    }
                    call.respond(mapOf("status" to "confirmed"))
                }
            }
            get("/session") {
                call.safe { call.respond(withContext(Dispatchers.IO) { service.profile(call.mobileToken()) }) }
            }
            delete("/session") {
                call.safe {
                    withContext(Dispatchers.IO) { service.revoke(call.mobileToken()) }
                    call.respond(mapOf("status" to "revoked"))
                }
            }
            get("/workspaces/{org}/devices") {
                call.safe {
                    call.respond(withContext(Dispatchers.IO) { service.devices(call.request.cookies["mobimarkt_session"], checkedUuid(call.parameters["org"])) })
                }
            }
            delete("/workspaces/{org}/devices/{device}") {
                call.safe {
                    call.checkBrowserOrigin(settings)
                    withContext(Dispatchers.IO) {
                        service.revokeDevice(call.request.cookies["mobimarkt_session"], checkedUuid(call.parameters["org"]), checkedUuid(call.parameters["device"]))
                    }
                    call.respond(mapOf("status" to "revoked"))
                }
            }
            get("/projects") {
                call.safe { call.respond(withContext(Dispatchers.IO) { service.projects(call.mobileToken()) }) }
            }
            route("/projects/{id}/listing/{locale}") {
                get {
                    call.safe { call.respond(withContext(Dispatchers.IO) {
                        service.listing(call.mobileToken(), checkedUuid(call.parameters["id"]), call.locale())
                    }) }
                }
                patch {
                    call.safe {
                        val input = call.strictBody<ListingEdit>()
                        call.respond(withContext(Dispatchers.IO) {
                            service.editListing(call.mobileToken(), checkedUuid(call.parameters["id"]), call.locale(), call.revision(), input)
                        })
                    }
                }
            }
            get("/releases") {
                call.safe { call.respond(withContext(Dispatchers.IO) { service.releases(call.mobileToken()) }) }
            }
            route("/releases/{id}") {
                get { call.safe { call.respond(withContext(Dispatchers.IO) { service.release(call.mobileToken(), checkedUuid(call.parameters["id"])) }) } }
                patch("/notes") {
                    call.safe {
                        val input = call.strictBody<ReleaseNotesEdit>()
                        call.respond(withContext(Dispatchers.IO) {
                            service.editReleaseNotes(call.mobileToken(), checkedUuid(call.parameters["id"]), call.revision(), input)
                        })
                    }
                }
                post("/submit") {
                    call.safe {
                        val input = call.strictBody<MobileSubmit>()
                        call.respond(HttpStatusCode.Accepted, withContext(Dispatchers.IO) {
                            service.submit(call.mobileToken(), checkedUuid(call.parameters["id"]), call.request.headers["Idempotency-Key"].orEmpty(), input)
                        })
                    }
                }
            }
        }
        post("/api/v1/organizations/{org}/projects") {
            call.safe {
                val credentials = call.webCredentials(settings)
                val body = call.strictBody<ProjectEdit>()
                call.respond(HttpStatusCode.Created, withContext(Dispatchers.IO) {
                    projects.create(call.parameters["org"].orEmpty(), credentials.first, credentials.second, body)
                })
            }
        }
        route("/api/v1/organizations/{org}/projects/{id}") {
            patch {
                call.safe {
                    val credentials = call.webCredentials(settings)
                    val body = call.strictBody<ProjectEdit>()
                    call.respond(withContext(Dispatchers.IO) {
                        projects.update(call.parameters["org"].orEmpty(), credentials.first, credentials.second,
                            checkedUuid(call.parameters["id"]), call.revision(), body)
                    })
                }
            }
            put("/listing") {
                call.safe {
                    val credentials = call.webCredentials(settings)
                    val body = call.strictBody<WebListingEdit>()
                    call.respond(withContext(Dispatchers.IO) {
                        projects.listing(call.parameters["org"].orEmpty(), credentials.first, credentials.second,
                            checkedUuid(call.parameters["id"]), call.revision(), body)
                    })
                }
            }
            post("/store-apps") {
                call.safe {
                    val credentials = call.webCredentials(settings)
                    val body = call.strictBody<StoreMapping>()
                    call.respond(withContext(Dispatchers.IO) {
                        projects.mapping(call.parameters["org"].orEmpty(), credentials.first, credentials.second,
                            checkedUuid(call.parameters["id"]), call.revision(), body)
                    })
                }
            }
            put("/assignments") {
                call.safe {
                    val credentials = call.webCredentials(settings)
                    val body = call.strictBody<MediaAssignment>()
                    call.respond(withContext(Dispatchers.IO) {
                        projects.assign(call.parameters["org"].orEmpty(), credentials.first, credentials.second,
                            checkedUuid(call.parameters["id"]), call.revision(), body)
                    })
                }
            }
        }
        post("/api/v1/organizations/{org}/projects/{id}/releases") {
            call.safe {
                val credentials = call.webCredentials(settings)
                val body = call.strictBody<WebDraft>()
                call.respond(HttpStatusCode.Created, withContext(Dispatchers.IO) {
                    web.create(call.parameters["org"].orEmpty(), credentials.first, credentials.second, checkedUuid(call.parameters["id"]), body)
                })
            }
        }
        route("/api/v1/organizations/{org}/releases/{id}") {
            patch {
                call.safe {
                    val credentials = call.webCredentials(settings)
                    val body = call.strictBody<WebDraft>()
                    call.respond(withContext(Dispatchers.IO) {
                        web.edit(call.parameters["org"].orEmpty(), credentials.first, credentials.second,
                            checkedUuid(call.parameters["id"]), call.revision(), body)
                    })
                }
            }
            post("/preflight") {
                call.safe {
                    val credentials = call.webCredentials(settings)
                    call.respond(withContext(Dispatchers.IO) {
                        web.preflight(call.parameters["org"].orEmpty(), credentials.first, credentials.second, checkedUuid(call.parameters["id"]))
                    })
                }
            }
            post("/plans/{plan}/approve") {
                call.safe {
                    val credentials = call.webCredentials(settings)
                    val body = call.strictBody<WebApproval>()
                    call.respond(withContext(Dispatchers.IO) {
                        web.approve(call.parameters["org"].orEmpty(), credentials.first, credentials.second, checkedUuid(call.parameters["id"]),
                            checkedUuid(call.parameters["plan"]), body.planHash)
                    })
                }
            }
        }
        post("/api/v1/organizations/{org}/releases/{id}/deploy") {
            call.safe {
                val bearer = call.request.headers[HttpHeaders.Authorization]
                if (bearer.isNullOrEmpty()) call.checkBrowserOrigin(settings)
                val body = call.strictBody<WebSubmit>()
                demand(body.executionIntent == "SUBMIT_FOR_REVIEW", 422, "INVALID_INTENT", "Invalid release execution intent.")
                call.respond(HttpStatusCode.Accepted, withContext(Dispatchers.IO) {
                    service.webSubmit(call.request.cookies["mobimarkt_session"], bearer,
                        call.parameters["org"].orEmpty(), checkedUuid(call.parameters["id"]),
                        call.request.headers["Idempotency-Key"].orEmpty(),
                        MobileSubmit(body.planId, body.planHash, body.targetIds, body.partial))
                })
            }
        }
    }
}

private fun Application.applicationLog(error:Throwable) {
    log.error("Mobimarkt worker cycle failed, type={}",error.javaClass.simpleName)
}

@kotlinx.serialization.Serializable
private data class WebSubmit(
    val planId: String,
    val planHash: String,
    val targetIds: List<String>,
    val partial: Boolean = false,
    val executionIntent: String = "SUBMIT_FOR_REVIEW"
)

internal suspend fun ApplicationCall.safe(block: suspend () -> Unit) {
    response.headers.append(HttpHeaders.CacheControl, "no-store")
    response.headers.append("X-Content-Type-Options", "nosniff")
    try {
        block()
    } catch (error: Problem) {
        respond(HttpStatusCode.fromValue(error.status), ApiError(ErrorDetail(error.code, error.message)))
    } catch (_: SerializationException) {
        respond(HttpStatusCode.BadRequest, ApiError(ErrorDetail("INVALID_JSON", "The request does not match the allowed fields.")))
    } catch (canceled: CancellationException) {
        throw canceled
    } catch (error: SQLException) {
        application.log.error("Mobimarkt database request failed, SQL state={}", error.sqlState)
        respond(HttpStatusCode.InternalServerError, ApiError(ErrorDetail("DATABASE", "The workspace request could not be completed.")))
    } catch (error: Exception) {
        application.log.error("Mobimarkt Ktor request failed, type={}", error.javaClass.simpleName)
        respond(HttpStatusCode.InternalServerError, ApiError(ErrorDetail("INTERNAL", "The request could not be completed.")))
    }
}

internal suspend inline fun <reified T> ApplicationCall.strictBody(): T {
    demand(request.contentType().withoutParameters() == ContentType.Application.Json, 415, "CONTENT_TYPE", "Send a JSON request.")
    val channel = receiveChannel()
    val buffer = ByteArray(4096)
    val out = ByteArrayOutputStream()
    while (true) {
        val size = channel.readAvailable(buffer, 0, buffer.size)
        if (size == -1) break
        demand(out.size() + size <= 96 * 1024, 413, "BODY_TOO_LARGE", "The request exceeds the allowed size.")
        out.write(buffer, 0, size)
    }
    return codec.decodeFromString<T>(out.toString(Charsets.UTF_8))
}

internal fun ApplicationCall.checkBrowserOrigin(settings: Settings) =
    demand(request.headers[HttpHeaders.Origin] == settings.origin, 403, "ORIGIN_DENIED", "Request origin does not match this workspace.")
private fun ApplicationCall.webCredentials(settings: Settings): Pair<String?, String?> {
    val bearer = request.headers[HttpHeaders.Authorization]
    if (bearer.isNullOrEmpty()) checkBrowserOrigin(settings)
    return request.cookies["mobimarkt_session"] to bearer
}
private fun ApplicationCall.mobileToken() = request.headers[HttpHeaders.Authorization]?.let { if (it.startsWith("Bearer ")) it.substring(7) else null }
private fun ApplicationCall.revision() = request.headers[HttpHeaders.IfMatch]?.trim('"')?.toIntOrNull()
    ?: throw Problem(409, "REVISION_REQUIRED", "Supply the current revision in If-Match.")
private fun ApplicationCall.locale() = parameters["locale"]?.takeIf { Regex("^[A-Za-z0-9-]{2,45}$").matches(it) }
    ?: throw Problem(400, "INVALID_LOCALE", "Select a valid listing locale.")
