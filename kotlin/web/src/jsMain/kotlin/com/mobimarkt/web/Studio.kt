package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.MarketPrices
import kotlinx.browser.window
import kotlinx.serialization.json.*
import org.jetbrains.compose.web.attributes.*
import org.jetbrains.compose.web.dom.*

@Composable internal fun AiKeys(data:Console){
    var config by remember{mutableStateOf(empty)}
    val state=actions()
    suspend fun reload(){config=request(data.api+"/ai").jsonObject}
    LaunchedEffect(Unit){state.run{reload()}}
    H1{buttonText("AI provider keys")}
    P{Text(t("Provider API usage is billed by your AI provider."))}
    if(!config.flag("configured")&&config.isNotEmpty())Message(if(config.flag("demo"))"Demo backgrounds and prompt refinement are simulated." else "Personal key storage requires a configured KMS.")
    Feedback(state)
    Div({classes("grid","two")}){
        config.items("providers").forEach{provider->
            val id=provider.string("id")
            var token by remember(id){mutableStateOf("")}
            Article({classes("card","editor")}){
                H3{Text(provider.string("name"))}
                P{Text(t(if(provider.flag("image"))"Image generation" else "Prompt refinement"))}
                Small{Text(provider.string("model"))}
                if(provider.flag("connected"))Message(t("Connected"))
                if(config.flag("configured")){
                    Field("API key",token,InputType.Password){token=it}
                    RowClass{
                        WorkButton("Save key",!state.busy&&token.isNotBlank()){state.run("Key saved.") {
                            val value=token;token=""
                            request(data.api+"/ai/"+id,"PUT",payload("apiKey" to value));reload()
                        }}
                        if(provider.flag("connected"))WorkButton("Revoke",!state.busy,"secondary"){state.run("Key revoked."){
                            request(data.api+"/ai/"+id,"DELETE");reload()
                        }}
                    }
                }
                A(href=provider.string("docs")){Text("Provider documentation ↗")}
            }
        }
    }
}

private data class Size(val width:Int,val height:Int){ override fun toString()="$width × $height" }
private fun JsonObject.sizes()=(get("presets") as? JsonArray)?.map{entry->Size(entry.jsonArray[0].jsonPrimitive.int,entry.jsonArray[1].jsonPrimitive.int)}.orEmpty()

@Composable internal fun ScreenshotStudio(data:Console,project:JsonObject){
    val state=actions()
    val id=project.string("id")
    var catalog by remember{mutableStateOf(empty)}
    var keys by remember{mutableStateOf(empty)}
    var store by remember{mutableStateOf("GOOGLE_PLAY")}
    val slots=catalog.items("slots").filter{it.string("store")==store}
    var selectedSlot by remember{mutableStateOf("")}
    val current=slots.find{it.string("id")==selectedSlot}?:slots.firstOrNull()?:empty
    val slot=current.string("id")
    val sizes=current.sizes()
    var selectedSize by remember(slot){mutableStateOf("")}
    val size=sizes.find{it.toString()==selectedSize}?:sizes.firstOrNull()
    var selectedCapture by remember{mutableStateOf("")}
    val images=data.files(id).filter{it.string("kind")=="asset"}
    val captures=images.filter{it.obj("screenshot").isEmpty()}
    val capture=selectedCapture.ifBlank{captures.firstOrNull()?.string("id").orEmpty()}
    var provider by remember{mutableStateOf("openai")}
    var prompt by remember{mutableStateOf("")}
    var draftId by remember(slot){mutableStateOf("")}
    var chosen by remember(slot){mutableStateOf("")}
    var confirmed by remember(slot){mutableStateOf(false)}
    var locale by remember{mutableStateOf(project.string("locale"))}
    val ownKeys=keys.items("providers").filter{it.flag("image")}
    val demo=data.workspace.flag("demo")
    val reviewId=chosen.ifBlank{draftId}
    val image=images.find{it.string("id")==reviewId}

    LaunchedEffect(id){state.run{
        catalog=request("/api/console/media-catalog").jsonObject
        keys=request(data.api+"/ai").jsonObject
    }}
    H2{buttonText("Screenshot studio")}
    P{Text(t("Start with your app capture and use your own AI key to create the surrounding artwork."))}
    RowClass{
        A(href=data.url+"/ai"){buttonText("AI provider keys")}
        A(href=catalog.obj("docs").string(store).ifBlank{"#main"}){Text("Store specifications ↗")}
    }
    Feedback(state)
    if(data.canEdit)Upload(data,project,true,state){selectedCapture=it.string("id");chosen=it.string("id");confirmed=false}
    Div({classes("grid","two","studio")}){
        Article({classes("card","editor")}){
            H3{buttonText("Choose devices")}
            Choices("Store",store,listOf("GOOGLE_PLAY" to "Google Play","APPLE_APP_STORE" to "Apple App Store")){
                store=it;selectedSlot="";confirmed=false
            }
            Choices("Device slot",slot,slots.map{it.string("id") to it.string("name")}){selectedSlot=it;confirmed=false}
            if(size!=null)Choices("Size",size.toString(),sizes.map{it.toString() to it.toString()}){selectedSize=it}
            if(current.string("notes").isNotEmpty())Small{Text(current.string("notes"))}
            if(current.flag("rawOnly"))Message(t("Original app capture only"))
            else if(data.canEdit){
                Choices("Capture",capture,captures.map{it.string("id") to it.string("name")}){selectedCapture=it}
                Choices("Provider",provider,ownKeys.map{it.string("id") to it.string("name")+
                    if(!demo&&!it.flag("connected")) " · key needed" else ""}){provider=it}
                MultiField("Art direction prompt",prompt){prompt=it.take(2000)}
                RowClass{
                    if(demo||keys.items("providers").any{it.string("id")=="claude"&&it.flag("connected")})
                        WorkButton("Refine with Claude",!state.busy&&prompt.trim().length>=3,"secondary"){
                            state.run{prompt=request(data.api+"/ai/claude/refine","POST",payload("prompt" to prompt)).jsonObject.string("prompt")}
                        }
                    val available=demo||ownKeys.any{it.string("id")==provider&&it.flag("connected")}
                    WorkButton("Generate draft",!state.busy&&capture.isNotBlank()&&prompt.trim().length>=3&&size!=null&&available){
                        state.run("Screenshot draft generated.") {
                            val dimensions=size?:return@run
                            val body=buildJsonObject{put("sourceId",capture);put("slotId",slot);put("width",dimensions.width);put("height",dimensions.height)
                                put("provider",provider);put("prompt",prompt)}
                            val asset=request(data.api+"/projects/$id/screenshot-drafts","POST",body,requestKey=unique()).jsonObject
                            draftId=asset.string("id");chosen=draftId;confirmed=false;data.refresh()
                        }
                    }
                }
            }
        }
        Article({classes("card","editor")}){
            H3{buttonText("Review screenshot")}
            Choices("Existing image",reviewId,listOf("" to "Select image")+images.filter{it.obj("screenshot").isEmpty()||it.obj("screenshot").string("slotId")==slot}.map{it.string("id") to it.string("name")}){
                chosen=it;confirmed=false
            }
            image?.let{asset->
                val src=data.api+"/files/"+asset.string("id")+"/content"
                Img(src=src,alt=asset.string("name"),attrs={classes("studio-image")})
                RowClass{Small{Text(asset.number("width").toString()+" × "+asset.number("height"))};Cta("Download",src,"secondary")}
            }
            Choices("Listing locale",locale,project.obj("listing").keys.map{it to it}){locale=it;confirmed=false}
            Label(attrs={classes("checkbox")}){
                Input(InputType.Checkbox,attrs={checked(confirmed);onInput{confirmed=it.value}})
                Text(t("I confirm this shows the app in use."))
            }
            if(data.canEdit)WorkButton("Assign to slot",!state.busy&&image!=null&&confirmed&&slot.isNotBlank()){
                state.run("Screenshot assigned.") {
                    request(data.api+"/projects/$id/screenshot-review","POST",buildJsonObject{
                        put("assetId",reviewId);put("slotId",slot);put("locale",locale);put("revision",project.number("revision"));put("confirmedCapture",confirmed)
                    })
                    confirmed=false;data.refresh()
                }
            }
        }
    }
    val assigned=data.workspace.items("assignments").filter{it.string("projectId")==id&&it.string("store")==store}
    if(assigned.isNotEmpty()){
        H3({classes("spaced")}){Text("Reviewed screenshots")}
        Div({classes("grid","three","spaced")}){
            assigned.forEach{entry->
                Article({classes("card")}){
                    val src=data.api+"/files/"+entry.string("assetId")+"/content"
                    Img(src=src,alt=entry.string("slot"),attrs={classes("asset-thumb")})
                    Small{Text((slots.find{it.string("id")==entry.string("slot")}?.string("name")?:entry.string("slot"))+" · "+entry.string("locale"))}
                }
            }
        }
    }
}
@Composable internal fun Billing(data:Console){
    val state=actions()
    var status by remember{mutableStateOf(empty)}
    var catalog by remember{mutableStateOf(empty)}
    val query=window.location.search
    fun pick(key:String)=query.removePrefix("?").split('&').map{it.split('=',limit=2)}.firstOrNull{it.size==2&&it[0]==key}?.get(1)
    var plan by remember{mutableStateOf(pick("plan")?.takeIf{it in listOf("solo","team")} ?:"solo")}
    var period by remember{mutableStateOf(pick("cadence")?.takeIf{it in listOf("month","year")} ?:"month")}
    var currency by remember{mutableStateOf(pick("currency")?.takeIf{code->MarketPrices.any{it.currency==code}}?:"USD")}
    LaunchedEffect(Unit){state.run{
        status=request(data.api+"/billing").jsonObject;catalog=request("/api/console/pricing").jsonObject
    }}
    H1{buttonText("Billing")}
    Article({classes("card","editor")}){
        H3{Text(status.string("plan").ifBlank{"free"}.replaceFirstChar{it.uppercase()})}
        Small{Text(status.string("status"))}
        if(data.provisions=="OWNER"&&!data.workspace.flag("demo")){
            if(status.string("status") in listOf("active","trialing","past_due","unpaid","paused","incomplete")){
                WorkButton("Manage subscription",!state.busy){state.run{
                    val opened=request(data.api+"/billing/portal","POST",empty).jsonObject.string("url");window.location.assign(opened)
                }}
            }else{
                Choices("Plan",plan,listOf("solo" to "Solo","team" to "Team")){plan=it}
                Choices("Billing period",period,listOf("month" to t("Monthly"),"year" to t("Yearly"))){period=it}
                Choices("Currency",currency,MarketPrices.map{it.currency to it.currency}){currency=it}
                val amount=MarketPrices.first{it.currency==currency}.amount(plan,period)?:0
                Span({classes("bold")}){Text(formatMoney(amount,currency,Locale.current))}
                val available="$plan.$period.$currency" in catalog.strings("available")
                WorkButton("Continue to checkout",!state.busy&&available){state.run{
                    val opened=request(data.api+"/billing/checkout","POST",payload("plan" to plan,"cadence" to period,"currency" to currency)).jsonObject.string("url")
                    window.location.assign(opened)
                }}
                if(!available)Message(t("Checkout is not yet available for this currency."))
            }
        }else Message("Billing management requires a real workspace owner.")
        if(query.contains("checkout=received"))Message("Payment received by Checkout. Subscription status updates after the verified webhook.")
        Feedback(state)
    }
}
