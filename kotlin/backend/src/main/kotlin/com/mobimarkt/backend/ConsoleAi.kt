package com.mobimarkt.backend

import java.net.URI
import java.net.http.HttpRequest
import java.nio.file.Files
import java.time.Duration
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.services.kms.KmsClient
import software.amazon.awssdk.services.kms.model.DecryptRequest
import software.amazon.awssdk.services.kms.model.EncryptRequest

@Serializable internal data class AiKeyEdit(val apiKey:String)
@Serializable internal data class RefinePrompt(val prompt:String)
@Serializable internal data class DraftImage(val sourceId:String,val slotId:String,val width:Int,val height:Int,val provider:String,val prompt:String)
@Serializable internal data class ReviewImage(val assetId:String,val slotId:String,val locale:String,val revision:Int,val confirmedCapture:Boolean)
internal val mediaCatalog:JsonObject by lazy{
    val source=requireNotNull(ConsoleAi::class.java.getResourceAsStream("/media-catalog.json")).bufferedReader().use{it.readText()}
    codec.parseToJsonElement(source).jsonObject
}
internal class ConsoleAi(private val console:ConsoleData,private val objects:ObjectStore) {
    private val key=System.getenv("MOBIMARKT_AI_KMS_KEY_ID")
    private val purpose = System.getenv("MOBIMARKT_AI_CONTEXT_PURPOSE")?.takeIf { it.isNotBlank() } ?: "mobimarkt-ai-key"
    private val kms by lazy{KmsClient.create()}
    private fun context(workspace:JsonObject,actor:Member,provider:String)=mapOf(
        "purpose" to purpose,"workspace" to workspace.text("id"),"user" to digest(actor.subject),"provider" to provider)
    private fun provider(id:String)=mediaCatalog.arr("providers").find{it.text("id")==id}
        ?:throw Problem(422,"UNKNOWN_AI_PROVIDER","Select a supported AI provider.")
    private fun slot(id:String)=mediaCatalog.arr("slots").find{it.text("id")==id}
        ?:throw Problem(422,"UNKNOWN_SCREENSHOT_SLOT","Select a supported screenshot device slot.")

    fun keys(cookie:String?,slug:String)=console.access(cookie,slug){db,org,actor->
        val rows=db.query("SELECT provider,updated_at FROM ai_credentials WHERE org_id=? AND subject_hash=?",
            checkedUuid(org.text("id")),digest(actor.subject)){it.getString("provider") to it.instant("updated_at").toString()}.toMap()
        buildJsonObject{put("configured",!key.isNullOrBlank()&&!actor.demo);put("demo",actor.demo)
            put("providers",JsonArray(mediaCatalog.arr("providers").map{p->p.with("connected" to JsonPrimitive(p.text("id") in rows),
                "updatedAt" to rows[p.text("id")]?.let(::JsonPrimitive))}))}
    }
    fun saveKey(cookie:String?,slug:String,id:String,input:AiKeyEdit){
        val raw=input.apiKey.trim()
        provider(id)
        demand(raw.length in 12..2000&&raw.all{it.code in 33..126},422,"INVALID_AI_KEY","Enter a valid API credential.")
        console.access(cookie,slug,"read",true){db,org,actor->
            demand(!actor.demo&&!key.isNullOrBlank(),503,"AI_KEYS_DISABLED","AI credential storage needs production KMS configuration.")
            val data=kms.encrypt(EncryptRequest.builder().keyId(key).encryptionContext(context(org,actor,id))
                .plaintext(SdkBytes.fromUtf8String(raw)).build()).ciphertextBlob().asByteArray()
            db.execute("""INSERT INTO ai_credentials VALUES(?,?,?,?,now()) ON CONFLICT(org_id,subject_hash,provider)
                DO UPDATE SET ciphertext=EXCLUDED.ciphertext,updated_at=now()""",checkedUuid(org.text("id")),digest(actor.subject),id,
                Base64.getEncoder().encodeToString(data))
            db.audit(org,actor.name,"ai.key_updated",id)
        }
    }
    fun deleteKey(cookie:String?,slug:String,id:String){
        provider(id)
        console.access(cookie,slug,"read",true){db,org,actor->
            db.execute("DELETE FROM ai_credentials WHERE org_id=? AND subject_hash=? AND provider=?",
                checkedUuid(org.text("id")),digest(actor.subject),id)
            db.audit(org,actor.name,"ai.key_revoked",id)
        }
    }
    private fun credential(row:String?,org:JsonObject,actor:Member,provider:String):String{
        demand(!key.isNullOrBlank()&&row!=null,422,"AI_KEY_REQUIRED","Connect the selected provider in your AI settings.")
        return kms.decrypt(DecryptRequest.builder().keyId(key).encryptionContext(context(org,actor,provider))
            .ciphertextBlob(SdkBytes.fromByteArray(Base64.getDecoder().decode(row))).build()).plaintext().asUtf8String()
    }

    fun refine(cookie:String?,slug:String,input:RefinePrompt):String{
        requirePrompt(input.prompt)
        val prepared=console.access(cookie,slug,"metadata"){db,org,actor->
            if(actor.demo) return@access Triple(org,actor,null)
            db.limits("ai-refine:"+org.text("id")+actor.subject,12,300)
            Triple(org,actor,db.query("SELECT ciphertext FROM ai_credentials WHERE org_id=? AND subject_hash=? AND provider='claude'",
                checkedUuid(org.text("id")),digest(actor.subject)){it.getString("ciphertext")}.firstOrNull())
        }
        if(prepared.second.demo)return "Studio background, clear visual hierarchy, no lettering or app interface. "+input.prompt.take(300)
        val secret=credential(prepared.third,prepared.first,prepared.second,"claude")
        val payload=buildJsonObject{
            put("model",provider("claude").text("model"));put("max_tokens",240);put("system","Refine this draft into one visual background prompt. Do not generate a UI, text, or claims about features. Return only the refined prompt.")
            put("messages",buildJsonArray{add(buildJsonObject{put("role","user");put("content",input.prompt.trim())})})
        }
        val result=providerRequest("https://api.anthropic.com/v1/messages",payload,mapOf("x-api-key" to secret,"anthropic-version" to "2023-06-01"),120_000)
        val output=result.arr("content").filter{it.text("type")=="text"}.joinToString(" "){it.text("text")}.trim()
        demand(output.isNotEmpty(),502,"AI_EMPTY","Claude returned no prompt.")
        return output.take(2000)
    }

    fun generate(cookie:String?,slug:String,projectId:UUID,requestKey:String,input:DraftImage):JsonObject{
        validateKey(requestKey)
        requirePrompt(input.prompt)
        val capability=provider(input.provider)
        val target=slot(input.slotId)
        demand(capability.flag("image")&&!target.flag("rawOnly"),422,"IMAGE_OPERATION_UNAVAILABLE","The provider or slot does not support composed art.")
        demand(slotAccepts(target,input.width,input.height),422,"SCREENSHOT_DIMENSIONS","Choose dimensions supported by the target slot.")
        val requestDigest=digest(codec.encodeToString(input))
        data class Prepared(val org:JsonObject,val actor:Member,val credential:String?,val record:JsonObject?)
        val ready=console.access(cookie,slug,"metadata",true){db,org,actor->
            val project=org.find("projects",projectId);val capture=org.find("files",checkedUuid(input.sourceId))
            demand(capture.text("projectId")==project.text("id")&&capture.text("inspection")=="IMAGE_VERIFIED"&&capture["screenshot"]==null,
                422,"CAPTURE_REQUIRED","Choose an original app capture uploaded to this project.")
            val orgId=checkedUuid(org.text("id"));val subject=digest(actor.subject)
            val existing=db.query("SELECT digest,state,result FROM ai_screenshot_jobs WHERE org_id=? AND subject_hash=? AND request_key=?",
                orgId,subject,requestKey){Triple(it.getString("digest"),it.getString("state"),it.getString("result"))}.firstOrNull()
            if(existing!=null) {
                demand(existing.first==requestDigest,409,"IDEMPOTENCY_CONFLICT","This request key was used for a different screenshot.")
                demand(existing.second=="DONE"&&existing.third!=null,409,"GENERATION_EXISTS","That request has already been attempted.")
                return@access Prepared(org,actor,null,codec.parseToJsonElement(existing.third!!).jsonObject)
            }
            db.limits("ai-generate:"+org.text("id")+actor.subject,6,300)
            val cipher=if(actor.demo)null else db.query("SELECT ciphertext FROM ai_credentials WHERE org_id=? AND subject_hash=? AND provider=?",
                orgId,subject,input.provider){it.getString("ciphertext")}.firstOrNull()
            demand(actor.demo||cipher!=null&&!key.isNullOrBlank(),422,"AI_KEY_REQUIRED","Connect the selected image provider in your AI settings.")
            db.execute("INSERT INTO ai_screenshot_jobs (org_id,subject_hash,request_key,digest,state) VALUES (?,?,?,?,'STARTED')",orgId,subject,requestKey,requestDigest)
            Prepared(org,actor,cipher,null)
        }
        ready.record?.let{return it}
        val orgId=checkedUuid(ready.org.text("id"));val subject=digest(ready.actor.subject)
        val temp=objects.temp()
        try{
            val screenshot=objects.open(orgId.toString(),checkedUuid(input.sourceId),ready.actor.demo).use{decodeScreen(it.readNBytes(20*1024*1024+1))}
            val background=if(ready.actor.demo)null else decodeScreen(generateArt(capability,credential(ready.credential,ready.org,ready.actor,input.provider),input.prompt,input.width>=input.height))
            val bytes=composeScreen(input.width,input.height,screenshot,background)
            demand(bytes.size<=8*1024*1024,422,"SCREENSHOT_SIZE","The generated image exceeds the 8 MB export limit. Choose a smaller preset.")
            Files.write(temp,bytes)
            return console.access(cookie,slug,"metadata",true){db,org,actor->
                val id=UUID.randomUUID()
                val record=buildJsonObject {
                    put("id",id.toString());put("projectId",projectId.toString());put("name",input.slotId.lowercase()+"-draft.png")
                    put("format","PNG");put("kind","asset");put("inspection","IMAGE_VERIFIED");put("media","image/png")
                    put("width",input.width);put("height",input.height);put("alpha",false);put("bytes",bytes.size);put("sha256",java.security.MessageDigest.getInstance("SHA-256").digest(bytes).hex());put("createdAt",now())
                    put("screenshot",buildJsonObject{put("sourceId",input.sourceId);put("slotId",input.slotId);put("provider",input.provider);put("demo",actor.demo)})
                }
                objects.put(org.text("id"),id,temp,"image/png",org.flag("demo"))
                db.saveWorkspace(org.with("files" to JsonArray(org.arr("files")+record)))
                db.execute("UPDATE ai_screenshot_jobs SET state='DONE',result=?::jsonb WHERE org_id=? AND subject_hash=? AND request_key=?",
                    record.toString(),orgId,subject,requestKey)
                db.audit(org,actor.name,"screenshot.generated",id.toString())
                record
            }
        }catch(error:Exception){
            console.pg.transaction{it.execute("UPDATE ai_screenshot_jobs SET state='FAILED' WHERE org_id=? AND subject_hash=? AND request_key=? AND state='STARTED'",orgId,subject,requestKey)}
            throw error
        }finally{Files.deleteIfExists(temp)}
    }

    fun review(cookie:String?,slug:String,projectId:UUID,input:ReviewImage)=console.access(cookie,slug,"metadata",true){db,org,actor->
        val project=org.find("projects",projectId)
        requireRevision(project,input.revision)
        val target=slot(input.slotId)
        val file=org.find("files",checkedUuid(input.assetId))
        demand(input.confirmedCapture,422,"CAPTURE_CONFIRMATION","Confirm this image accurately shows the app in use.")
        demand(file.text("projectId")==projectId.toString()&&file.text("inspection")=="IMAGE_VERIFIED"&&file.text("media") in setOf("image/png","image/jpeg")&&
            !file.flag("alpha")&&(file.value("bytes")?.toLongOrNull()?:Long.MAX_VALUE)<=8*1024*1024&&slotAccepts(target,file.number("width"),file.number("height")),
            422,"SCREENSHOT_CONSTRAINT","The image does not meet the device slot’s format, size, or opacity rules.")
        demand(file["screenshot"]==null||!target.flag("rawOnly")&&file.obj("screenshot").text("slotId")==input.slotId,
            422,"RAW_CAPTURE_REQUIRED","This slot needs an original capture or a draft generated for this exact device.")
        demand(input.locale in project.obj("listing"),422,"UNKNOWN_LOCALE","Select an existing project locale.")
        val all=org.arr("assignments")
        val existing=all.filter{it.text("projectId")==projectId.toString()&&it.text("locale")==input.locale&&it.text("slot")==input.slotId}
        if(existing.any{it.text("assetId")==input.assetId})return@access existing.first{it.text("assetId")==input.assetId}
        demand(existing.size<target.number("maximum"),422,"SCREENSHOT_COUNT","The device slot is full.")
        if(input.slotId=="APPLE_WATCH"){
            val other=all.filter{it.text("projectId")==projectId.toString()&&it.text("slot")==input.slotId}
            demand(other.all{assigned-> val prior=org.find("files",checkedUuid(assigned.text("assetId")));prior.number("width")==file.number("width")&&prior.number("height")==file.number("height")},
                422,"WATCH_SIZE","Use one Apple Watch size across all localizations.")
        }
        val assignment=buildJsonObject{put("assetId",input.assetId);put("projectId",projectId.toString());put("locale",input.locale)
            put("slot",input.slotId);put("store",target.text("store"));put("order",existing.size);put("reviewedAt",now())}
        db.saveWorkspace(org.replaceItem("projects",project.with("revision" to JsonPrimitive(input.revision+1))).with("assignments" to JsonArray(all+assignment)))
        db.audit(org,actor.name,"screenshot.reviewed",input.assetId)
        assignment
    }
}

internal fun slotAccepts(slot:JsonObject,w:Int,h:Int):Boolean{
    if(w<=0||h<=0)return false
    val exact=slot["exact"] as? JsonArray
    if(exact!=null)return exact.any{it.jsonArray[0].jsonPrimitive.int==w&&it.jsonArray[1].jsonPrimitive.int==h}
    if(minOf(w,h)<(if(slot.text("family")=="Watch")384 else 320)||maxOf(w,h)>3840||maxOf(w,h)>2*minOf(w,h))return false
    if(slot.text("family")=="Headset"&&(w<1920||h<1200))return false
    return slot.value("aspect")?.toDoubleOrNull()?.let{kotlin.math.abs(w.toDouble()/h-it)<.005}?:true
}
private fun requirePrompt(prompt:String)=demand(prompt.trim().length in 3..2000,422,"INVALID_PROMPT","Enter a prompt between 3 and 2,000 characters.")

private fun providerRequest(url:String,payload:JsonObject,headers:Map<String,String>,limit:Int):JsonObject{
    val request=HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(90)).header("Content-Type","application/json")
    headers.forEach{(header,value)->request.header(header,value)}
    val (status,body)=try{boundedResponse(request.POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build(),limit)}
        catch(error:java.io.IOException){throw Problem(502,"AI_UNAVAILABLE","The AI provider could not be reached.")}
    demand(status in 200..299,if(status==429)429 else 502,"AI_PROVIDER_RESPONSE",
        if(status==401||status==403)"The AI provider declined this key or its permissions." else "The AI provider returned HTTP $status.")
    return codec.parseToJsonElement(body).jsonObject
}
private fun generateArt(provider:JsonObject,secret:String,prompt:String,wide:Boolean):ByteArray{
    val description="Create only decorative background artwork for a genuine app screenshot. No devices, typography, UI, logos, or claims. Art direction: "+prompt.trim()
    val model=provider.text("model")
    val result=when(provider.text("id")){
        "openai"->providerRequest("https://api.openai.com/v1/images/generations",buildJsonObject{
            put("model",model);put("prompt",description);put("n",1);put("size",if(wide)"1536x1024" else "1024x1536");put("output_format","png")
        },mapOf("Authorization" to "Bearer $secret"),16*1024*1024)
        "gemini"->providerRequest("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",buildJsonObject{
            put("contents",buildJsonArray{add(buildJsonObject{put("parts",buildJsonArray{add(buildJsonObject{put("text",description)})})})})
            put("generationConfig",buildJsonObject{put("responseModalities",buildJsonArray{add(JsonPrimitive("IMAGE"))})})
        },mapOf("x-goog-api-key" to secret),16*1024*1024)
        "grok"->providerRequest("https://api.x.ai/v1/images/generations",buildJsonObject{
            put("model",model);put("prompt",description);put("n",1);put("response_format","b64_json");put("aspect_ratio",if(wide)"3:2" else "2:3")
        },mapOf("Authorization" to "Bearer $secret"),16*1024*1024)
        else->throw Problem(422,"IMAGE_OPERATION_UNAVAILABLE","Select an image-capable provider.")
    }
    val encoded=if(provider.text("id")=="gemini")result.arr("candidates").flatMap{it.obj("content").arr("parts")}
        .firstNotNullOfOrNull{it.obj("inlineData").value("data")?:it.obj("inline_data").value("data")}
      else result.arr("data").firstOrNull()?.value("b64_json")
    demand(!encoded.isNullOrBlank()&&encoded.length<=16*1024*1024,502,"AI_EMPTY","The provider did not return image bytes.")
    return Base64.getDecoder().decode(encoded)
}
