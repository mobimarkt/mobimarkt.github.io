package com.mobimarkt.web

import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlinx.serialization.json.*
import kotlin.js.Promise

internal val json=Json{ignoreUnknownKeys=true;explicitNulls=false}
internal val empty=JsonObject(emptyMap())
internal fun JsonObject.string(key:String)=(get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.flag(key:String)=(get(key) as? JsonPrimitive)?.booleanOrNull?:false
internal fun JsonObject.number(key:String)=(get(key) as? JsonPrimitive)?.intOrNull?:0
internal fun JsonObject.obj(key:String)=get(key) as? JsonObject?:empty
internal fun JsonObject.items(key:String)=(get(key) as? JsonArray)?.mapNotNull{it as? JsonObject}.orEmpty()
internal fun JsonObject.strings(key:String)=(get(key) as? JsonArray)?.map{it.jsonPrimitive.content}.orEmpty()
internal fun payload(vararg entries:Pair<String,String>)=buildJsonObject{entries.forEach{put(it.first,it.second)}}
internal fun encode(value:String):String=js("encodeURIComponent(value)") as String
internal fun unique():String=window.asDynamic().crypto.randomUUID() as String

internal suspend fun request(path:String,method:String="GET",data:JsonObject?=null,revision:Int?=null,requestKey:String?=null,raw:dynamic=null):JsonElement{
    val init=js("({})")
    init.method=method
    init.credentials="same-origin"
    val headers=js("({})")
    if(data!=null){headers["Content-Type"]="application/json";init.body=data.toString()}
    if(revision!=null)headers["If-Match"]=revision.toString()
    if(requestKey!=null)headers["Idempotency-Key"]=requestKey
    if(raw!=null)init.body=raw
    init.headers=headers
    val response=(window.asDynamic().fetch(path,init) as Promise<dynamic>).await()
    val text=(response.text() as Promise<String>).await()
    val parsed=runCatching{json.parseToJsonElement(text)}.getOrDefault(empty)
    if(response.ok!=true)throw IllegalStateException((parsed as? JsonObject)?.obj("error")?.string("message")?.ifBlank{null}
        ?: "Request failed (HTTP ${response.status}).")
    return parsed
}
