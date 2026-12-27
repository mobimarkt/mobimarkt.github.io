package com.mobimarkt.backend

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlinx.serialization.json.*
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.PutObjectRequest

internal class ObjectStore(
    private val data: Path = Path.of(System.getenv("MOBIMARKT_DATA_DIR") ?: ".mobimarkt").toAbsolutePath(),
    private val bucket: String? = System.getenv("MOBIMARKT_S3_BUCKET")
) {
    private val objects = data.resolve("objects")
    private val client by lazy {
        S3Client.builder().region(Region.of(System.getenv("AWS_REGION") ?: "us-east-1")).apply {
            System.getenv("MOBIMARKT_S3_ENDPOINT")?.let {endpointOverride(URI(it));forcePathStyle(true)}
        }.build()
    }
    private fun key(org:String,id:UUID)="organizations/$org/objects/$id"
    fun temp():Path { Files.createDirectories(data.resolve("staging"));return Files.createTempFile(data.resolve("staging"),"object-",".tmp") }
    fun put(org:String,id:UUID,file:Path,type:String,demo:Boolean) {
        if(bucket!=null&&!demo)client.putObject(PutObjectRequest.builder().bucket(bucket).key(key(org,id)).contentType(type).build(),RequestBody.fromFile(file))
        else { Files.createDirectories(objects);Files.move(file,objects.resolve(id.toString()),StandardCopyOption.ATOMIC_MOVE) }
    }
    fun open(org:String,id:UUID,demo:Boolean):InputStream =
        if(bucket!=null&&!demo) client.getObject(GetObjectRequest.builder().bucket(bucket).key(key(org,id)).build())
        else Files.newInputStream(objects.resolve(id.toString()))
}

internal class ConsoleMedia(private val console:ConsoleData,internal val objects:ObjectStore) {
    private val mediaSizes = mapOf("PNG" to "image/png","JPG" to "image/jpeg","JPEG" to "image/jpeg")
    private val builds=setOf("AAB","APK","IPA")

    suspend fun upload(cookie:String?,authorization:String?,slug:String,projectId:UUID,name:String,channel:ByteReadChannel):JsonObject{
        val format=name.substringAfterLast('.', "").uppercase()
        demand(name.length in 1..180&&name.none{it=='/'||it=='\\'||it.isISOControl()}&&(format in builds||format in mediaSizes),
            422,"FORMAT_UNSUPPORTED","Choose a PNG, JPEG, APK, AAB, or IPA file.")
        val demo=console.uploadAccess(cookie,authorization,slug,projectId){db,org,actor->
            db.limits("asset-upload:"+org.text("id")+actor.subject,25,60)
            org.find("projects",projectId);org.flag("demo")
        }
        val limit=if(format in mediaSizes) 20L*1024*1024 else if(demo) 64L*1024*1024 else 512L*1024*1024
        val temp=objects.temp()
        val hash=MessageDigest.getInstance("SHA-256")
        var size=0L
        try {
            Files.newOutputStream(temp).use{ out->
                val buffer=ByteArray(64*1024)
                while(true){
                    val count=channel.readAvailable(buffer,0,buffer.size)
                    if(count<0)break
                    size+=count
                    demand(size<=limit,413,"UPLOAD_LIMIT","The file exceeds the configured limit.")
                    hash.update(buffer,0,count);out.write(buffer,0,count)
                }
            }
            demand(size>0,422,"EMPTY_FILE","Choose a nonempty file.")
            val id=UUID.randomUUID()
            val inspection=if(format in mediaSizes) Files.newInputStream(temp).use {input->
                val info=ImageIO.createImageInputStream(input)?:throw Problem(422,"INVALID_IMAGE","The image could not be decoded.")
                info.use{stream->
                    val reader=ImageIO.getImageReaders(stream).asSequence().firstOrNull()?:throw Problem(422,"INVALID_IMAGE","The image could not be decoded.")
                    try{
                        reader.input=stream
                        val named=reader.formatName.uppercase()
                        demand(named==format||named=="JPEG"&&format=="JPG",422,"INVALID_IMAGE","The file format does not match its extension.")
                        verifyPixels(reader.getWidth(0),reader.getHeight(0))
                        val image=reader.read(0)
                        buildJsonObject{put("width",image.width);put("height",image.height);put("alpha",image.colorModel.hasAlpha());put("inspection","IMAGE_VERIFIED")}
                    }finally{reader.dispose()}
                }
            } else inspectArtifact(temp,format)
            return console.uploadAccess(cookie,authorization,slug,projectId,lock=true){db,org,member->
                val project=org.find("projects",projectId)
                val identifier=inspection.value("identifier")
                demand(identifier==null||identifier==project.text(if(format=="IPA")"ios" else "android"),422,"IDENTIFIER_MISMATCH","The artifact does not match the project identifier.")
                val type=mediaSizes[format]?:"application/zip"
                val record=JsonObject(inspection+buildJsonObject{
                    put("id",id.toString());put("projectId",projectId.toString());put("name",name);put("format",format)
                    put("kind",if(format in builds)"build" else "asset");put("bytes",size);put("sha256",hash.digest().hex())
                    put("media",type);put("createdAt",now())
                })
                objects.put(org.text("id"),id,temp,type,org.flag("demo"))
                db.saveWorkspace(org.with("files" to JsonArray(org.arr("files")+record)))
                db.audit(org,member.name,"asset.uploaded",id.toString())
                record
            }
        }finally{Files.deleteIfExists(temp)}
    }

    fun file(cookie:String?,slug:String,id:UUID)=console.access(cookie,slug){_,org,_->
        val record=org.find("files",id)
        demand(record.text("inspection")!="DEMO_FIXTURE",404,"NO_FILE","This fixture has no downloadable artifact.")
        record to objects.open(org.text("id"),id,org.flag("demo"))
    }
}

internal fun ByteArray.hex()=joinToString(""){"%02x".format(it)}
internal fun verifyPixels(w:Int,h:Int) = demand(w in 1..10000&&h in 1..10000&&w.toLong()*h<=32_000_000,
    422,"IMAGE_LIMIT","The image dimensions exceed the supported limit.")

private fun inspectArtifact(path:Path,format:String):JsonObject {
    try { ZipFile(path.toFile()).use{archive->
        demand(archive.size() in 1..100_000,422,"ARCHIVE_LIMIT","The artifact contains an unsupported number of entries.")
        val entries=archive.entries().asSequence()
        var found=false
        var total=0L
        entries.forEach{entry->
            demand(!entry.name.startsWith("/")&&entry.name.split('/','\\').none{it==".."}&&entry.size>=0,422,"ARCHIVE_ENTRY","The artifact contains an unsafe archive entry.")
            demand(entry.size<=2_000_000_000L&&total<=8_000_000_000L-entry.size,422,"ARCHIVE_LIMIT","The artifact expands beyond the configured limit.")
            total+=entry.size
            found=found||when(format){
                "APK"->entry.name=="AndroidManifest.xml"
                "AAB"->entry.name=="base/manifest/AndroidManifest.xml"
                else->Regex("^Payload/[^/]+\\.app/Info\\.plist$").matches(entry.name)
            }
        }
        demand(found,422,"INVALID_ARTIFACT","The archive does not contain the expected application structure.")
    }}catch(error:java.util.zip.ZipException){throw Problem(422,"INVALID_ARTIFACT","The artifact archive could not be read.")}
    val inspector=System.getenv("MOBIMARKT_BUILD_INSPECTOR")
    if(inspector.isNullOrBlank())return buildJsonObject{put("inspection","STRUCTURE_ONLY")}
    val log=Files.createTempFile("mobimarkt-inspect",".json")
    try{
        val process=ProcessBuilder(inspector,format,path.toString()).redirectOutput(log.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();throw Problem(422,"INSPECTOR_TIMEOUT","The signature verifier timed out.")}
        demand(process.exitValue()==0&&Files.size(log)<=16000,422,"SIGNATURE_INVALID","The signature verifier declined this artifact.")
        val result=codec.parseToJsonElement(Files.readString(log)).jsonObject
        val identifier=result.text("identifier");val versionCode=result.text("versionCode");val signer=result.text("signer")
        demand(identifier.isNotBlank()&&identifier.length<=255&&versionCode.matches(Regex("[0-9]{1,20}"))&&signer.matches(Regex("[a-fA-F0-9]{64}")),
            422,"INSPECTOR_RESPONSE","The verifier returned invalid identity metadata.")
        return buildJsonObject{put("identifier",identifier);put("versionCode",versionCode);put("signer",signer.lowercase());put("inspection","VERIFIED")}
    }finally{Files.deleteIfExists(log)}
}

internal fun decodeScreen(bytes:ByteArray):BufferedImage {
    val stream=ImageIO.createImageInputStream(ByteArrayInputStream(bytes))?:throw Problem(422,"INVALID_IMAGE","Could not decode the image.")
    return stream.use{
        val decoder=ImageIO.getImageReaders(it).asSequence().firstOrNull()?:throw Problem(422,"INVALID_IMAGE","Choose a PNG or JPEG image.")
        try{decoder.input=it;verifyPixels(decoder.getWidth(0),decoder.getHeight(0));decoder.read(0)}
        finally{decoder.dispose()}
    }
}

internal fun composeScreen(width:Int,height:Int,source:BufferedImage,background:BufferedImage?):ByteArray{
    verifyPixels(width,height)
    val image=BufferedImage(width,height,BufferedImage.TYPE_INT_RGB)
    val graphics=image.createGraphics()
    try{
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        graphics.color=Color(34,25,63);graphics.fillRect(0,0,width,height)
        if(background!=null){
            val scale=maxOf(width.toDouble()/background.width,height.toDouble()/background.height)
            val bw=(background.width*scale).toInt();val bh=(background.height*scale).toInt()
            graphics.drawImage(background,(width-bw)/2,(height-bh)/2,bw,bh,null)
        }
        val fit=minOf(width*.92/source.width,height*.92/source.height)
        val sw=maxOf(1,(source.width*fit).toInt());val sh=maxOf(1,(source.height*fit).toInt())
        graphics.color=Color(19,15,38);graphics.fillRoundRect((width-sw)/2-6,(height-sh)/2-6,sw+12,sh+12,16,16)
        graphics.drawImage(source,(width-sw)/2,(height-sh)/2,sw,sh,null)
    }finally{graphics.dispose()}
    return ByteArrayOutputStream().use{ImageIO.write(image,"PNG",it);it.toByteArray()}
}
