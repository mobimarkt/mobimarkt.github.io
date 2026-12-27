package com.mobimarkt.tools

import com.mobimarkt.contracts.MobileJson
import kotlinx.serialization.json.*

private data class Tool(val description:String,val args:List<String>)
private val definitions=linkedMapOf(
 "list_projects" to Tool("List projects allowed by the current token",emptyList()),
 "list_builds" to Tool("List build metadata for a project",listOf("projectId")),
 "get_release_status" to Tool("Read official or synthetic target states",listOf("releaseId")),
 "preflight_release" to Tool("Create a workspace plan before human approval",listOf("releaseId")),
 "submit_approved_release" to Tool("Queue approved targets with an explicit idempotency key",listOf("releaseId","planId","planHash","targets","requestKey"))
)
private fun toolList()=buildJsonObject{
    put("tools",JsonArray(definitions.map{(name,tool)->buildJsonObject{
        put("name",name);put("description",tool.description);put("inputSchema",buildJsonObject{
            put("type","object");put("additionalProperties",false)
            put("properties",buildJsonObject{
                if (name == "submit_approved_release") put("confirmProduction",stub("type" to "boolean"))
                tool.args.forEach{key->put(key,if(key=="targets")buildJsonObject{
                put("type","array");put("items",stub("type" to "string"))
            }else stub("type" to "string"))}})
            put("required",JsonArray(tool.args.map(::JsonPrimitive)))
        })
    }}))
}
private fun toolResult(text:String,error:Boolean=false)=buildJsonObject{
    put("content",buildJsonArray{add(stub("type" to "text","text" to text.take(95_000)))})
    if(error)put("isError",true)
}
internal fun mcp(api:Platform){
    generateSequence(::readlnOrNull).forEach{line->
        if(line.length>128_000)return@forEach
        val call=runCatching{MobileJson.parseToJsonElement(line).jsonObject}.getOrNull()?:return@forEach
        val requestId=call["id"]?:return@forEach
        val method=call.text("method")
        val params=call["params"] as? JsonObject?:noBody
        val reply=buildJsonObject{
            put("jsonrpc","2.0");put("id",requestId)
            if(method !in listOf("initialize","ping","tools/list","tools/call")){
                put("error",buildJsonObject{put("code",-32601);put("message","Unsupported method")})
            } else put("result",when(method){
                "initialize"->buildJsonObject{
                    put("protocolVersion","2025-11-25")
                    put("capabilities",buildJsonObject{put("tools",noBody)})
                    put("serverInfo",stub("name" to "mobimarkt","version" to "0.2.0"))
                }
                "ping"->noBody
                "tools/list"->toolList()
                else->try{
                    val args=params["arguments"] as? JsonObject?:noBody
                    val data=when(params.text("name")){
                        "list_projects"->api.call("/projects")
                        "list_builds"->api.call("/projects/"+id(args.text("projectId"))+"/builds")
                        "get_release_status"->api.call(api.release(args.text("releaseId")))
                        "preflight_release"->api.call(api.release(args.text("releaseId"))+"/preflight","POST",noBody)
                        "submit_approved_release"->api.call(api.release(args.text("releaseId"))+"/deploy","POST",buildJsonObject{
                            put("planId",id(args.text("planId")));put("planHash",args.text("planHash"))
                            val targets=args["targets"]?.jsonArray?:error("Explicit target array is required")
                            require(targets.size in 1..8)
                            put("targetIds",JsonArray(targets.map{JsonPrimitive(id(it.jsonPrimitive.content))}))
                            put("partial",false);put("confirmProduction",args["confirmProduction"] == JsonPrimitive(true))
                        },args.text("requestKey").also{require(it.isNotBlank())})
                        else->error("Unknown tool")
                    }
                    toolResult(data.toString())
                }catch(error:Exception){toolResult(error.message?:"Operation failed",true)}
            })
        }
        println(reply)
    }
}
