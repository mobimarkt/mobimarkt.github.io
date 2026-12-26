package com.shiponce.tools

import com.shiponce.contracts.MobileJson
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.UUID
import kotlinx.serialization.json.*

internal class Platform(origin:String,private val workspace:String,private val token:String){
    private val base=URI(origin)
    private val client=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(8)).build()
    private val root="/api/v1/organizations/"+part(workspace)
    init{
        require(!base.host?.trimEnd('.').equals("shiponce.github.io", ignoreCase = true)) { "Use your ShipOnce Ktor server for API access." }
        require(base.host!=null&&base.userInfo==null&&base.rawQuery==null&&base.rawFragment==null&&base.path in listOf("","/"))
        require(base.scheme=="https"||base.scheme=="http"&&base.host in listOf("localhost","127.0.0.1"))
        require(token.startsWith("md_")){"Set SHIPONCE_API_TOKEN to a project-scoped credential"}
        require(workspace.isNotBlank()){"Set SHIPONCE_WORKSPACE"}
    }
    fun call(endpoint:String,verb:String="GET",body:JsonObject?=null,key:String?=null):JsonElement{
        require(endpoint.startsWith("/")&&!endpoint.contains(".."))
        val builder=HttpRequest.newBuilder(base.resolve(root+endpoint)).timeout(Duration.ofSeconds(60))
            .header("Authorization","Bearer $token")
        if(body!=null)builder.header("Content-Type","application/json")
        key?.let{builder.header("Idempotency-Key",it)}
        builder.method(verb,if(body==null)HttpRequest.BodyPublishers.noBody()else HttpRequest.BodyPublishers.ofString(body.toString()))
        return response(builder.build())
    }
    fun upload(project:String,path:Path):JsonElement{
        require(Files.isRegularFile(path)){"Choose a local file"}
        val endpoint="/api/console/workspaces/"+part(workspace)+"/projects/"+id(project)+"/files?name="+part(path.fileName.toString())
        val builder=HttpRequest.newBuilder(base.resolve(endpoint)).timeout(Duration.ofMinutes(10)).header("Authorization","Bearer $token")
            .header("Content-Type","application/octet-stream").POST(HttpRequest.BodyPublishers.ofFile(path))
        return response(builder.build())
    }
    private fun response(request:HttpRequest):JsonElement{
        val result=client.send(request,HttpResponse.BodyHandlers.ofString())
        require(result.body().length<=2_000_000){"The response exceeded the CLI limit"}
        val data=MobileJson.parseToJsonElement(result.body())
        if(result.statusCode() !in 200..299)throw IllegalStateException(
            ((data as? JsonObject)?.get("error") as? JsonObject)?.text("message")?.ifBlank{null}?:"HTTP ${result.statusCode()}")
        return data
    }
    fun release(id:String)="/releases/"+com.shiponce.tools.id(id)
}
private fun part(value:String)=URLEncoder.encode(value,Charsets.UTF_8).replace("+","%20")
internal fun id(value:String)=UUID.fromString(value).toString()
internal fun JsonObject.text(key:String)=(get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun stub(vararg values:Pair<String,String>)=buildJsonObject{values.forEach{put(it.first,it.second)}}
internal val noBody=JsonObject(emptyMap())

fun main(args:Array<String>){
    if(args.firstOrNull()=="tunnel-check"){
        try {
            checkTunnelFile(args.drop(1))
            return
        } catch (_: Exception) {
            // A malformed input or exception may contain all or part of the credential.
            System.err.println("Tunnel check failed. Check the file, tunnel ID and optional private output path.")
            kotlin.system.exitProcess(1)
        }
    }
    if(args.firstOrNull()=="store-check"){
        try { println(checkStoreAccess(args.drop(1))); return }
        catch(error:Exception){System.err.println(error.message?:"Store access could not be verified");kotlin.system.exitProcess(1)}
    }
    if(args.firstOrNull()=="play-internal"){
        try { playInternal(args.drop(1)); return }
        catch(error:Exception){System.err.println(error.message?:"Play internal test could not be submitted");kotlin.system.exitProcess(1)}
    }
    if(args.isEmpty()||args[0]=="help"){
        println("shiponce apps list | builds list PROJECT | upload PROJECT FILE | release create PROJECT MANIFEST | release preflight RELEASE | release status RELEASE | release submit RELEASE PLAN HASH TARGET... | mcp")
        println("shiponce store-check play PACKAGE | store-check apple BUNDLE_ID")
        println("shiponce tunnel-check INPUT [--prepare PRIVATE.token]")
        return
    }
    try{
        val api=Platform(requireNotNull(System.getenv("SHIPONCE_API_URL")) { "Set SHIPONCE_API_URL to your Ktor origin." },System.getenv("SHIPONCE_WORKSPACE").orEmpty(),
            System.getenv("SHIPONCE_API_TOKEN").orEmpty())
        if(args[0]=="mcp"){mcp(api);return}
        val result=when(args.take(2).joinToString(" ")){
            "apps list" -> api.call("/projects")
            "builds list" -> api.call("/projects/"+id(args[2])+"/builds")
            "release create" -> api.call("/projects/"+id(args[2])+"/releases","POST",MobileJson.parseToJsonElement(Files.readString(Path.of(args[3]))).jsonObject)
            "release status" -> api.call(api.release(args[2]))
            "release preflight" -> api.call(api.release(args[2])+"/preflight","POST",noBody)
            "release submit" -> {
                val targets=args.drop(5).filterNot{it=="--partial"}
                require(targets.isNotEmpty()){"Choose at least one approved target"}
                api.call(api.release(args[2])+"/deploy","POST",buildJsonObject{
                    put("planId",id(args[3]));put("planHash",args[4]);put("targetIds",JsonArray(targets.map{JsonPrimitive(id(it))}))
                    put("partial","--partial" in args)
                },System.getenv("SHIPONCE_IDEMPOTENCY_KEY")?:UUID.randomUUID().toString())
            }
            else -> if(args[0]=="upload")api.upload(args[1],Path.of(args[2]))else error("Unknown command")
        }
        println(result)
    }catch(error:Exception){System.err.println(error.message?:"ShipOnce command failed");kotlin.system.exitProcess(1)}
}
