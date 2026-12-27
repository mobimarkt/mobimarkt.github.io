package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.MarketPrices
import com.mobimarkt.contracts.StoreCatalog
import com.mobimarkt.contracts.marketCurrency
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import org.jetbrains.compose.web.attributes.*
import org.jetbrains.compose.web.dom.*
import org.jetbrains.compose.web.renderComposable

fun main() {
    document.querySelector(".skip-link")?.setAttribute("href", window.location.pathname + window.location.search + "#main")
    document.getElementById("root")?.innerHTML=""
    renderComposable("root") { App() }
}
@Composable internal fun t(key:String)=label(key,Locale.current)
@Composable internal fun buttonText(key:String){Text(t(key))}
@Composable internal fun Cta(text:String,url:String,kind:String="primary"){
    val title=t(text);A(href=url,attrs={classes("btn",kind)}){Text(title)}
}
@Composable internal fun RowClass(name:String="row",content:@Composable ()->Unit){Div({classes(*name.split(' ').filter{it.isNotBlank()}.toTypedArray())}){content()}}
@Composable internal fun Message(text:String,error:Boolean=false){
    if(text.isNotBlank())Div({classes("notice");if(error)classes("error");attr("role",if(error)"alert" else "status")}){Text(text)}
}
@Composable internal fun Field(name:String,value:String,type:InputType<String> = InputType.Text, change:(String)->Unit){
    val caption=t(name)
    Label(attrs={classes("field")}){
        Span{Text(caption)}
        Input(type,attrs={value(value);attr("aria-label",caption);onInput{change(it.value)}})
    }
}
@Composable internal fun MultiField(name:String,value:String,change:(String)->Unit){
    val caption=t(name)
    Label(attrs={classes("field")}){
        Span{Text(caption)}
        TextArea(value,attrs={attr("aria-label",caption);attr("rows","4");onInput{change(it.value)}})
    }
}
@Composable internal fun Choices(name:String,value:String,options:List<Pair<String,String>>,change:(String)->Unit){
    val caption=t(name)
    Label(attrs={classes("field")}){
        Span{Text(caption)}
        Select(attrs={attr("aria-label",caption);onChange{change(it.value.orEmpty())}}){
            options.forEach{(key,label)->Option(value=key,attrs={if(key==value)selected()}){Text(label)}}
        }
    }
}
@Composable internal fun WorkButton(text:String,enabled:Boolean=true,kind:String="primary",run:()->Unit){
    val caption=t(text);Button(attrs={classes("btn",kind);if(!enabled)disabled();onClick{run()}}){Text(caption)}
}
internal class ActionState(private val scope:CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var error by mutableStateOf(false)
        private set
    fun run(success:String="",job:suspend ()->Unit){
        if(busy)return
        busy=true;message="";error=false
        scope.launch{
            try{job();message=success}
            catch(failure:kotlinx.coroutines.CancellationException){throw failure}
            catch(failure:Exception){message=failure.message?:"Request failed.";error=true}
            finally{busy=false}
        }
    }
}
@Composable internal fun actions() : ActionState {
    val scope=rememberCoroutineScope()
    return remember(scope){ActionState(scope)}
}
@Composable internal fun Feedback(state:ActionState){Message(state.message,state.error)}
@Composable private fun App(){
    val pages = document.querySelector("base[data-pages]") != null
    var view by remember { mutableStateOf(window.location.hash) }
    DisposableEffect(Unit) {
        val update: (org.w3c.dom.events.Event) -> Unit = {
            if (window.location.hash != "#main") {
                view = window.location.hash
                window.scrollTo(0.0,0.0)
            }
        }
        window.addEventListener("hashchange", update)
        onDispose { window.removeEventListener("hashchange", update) }
    }
    val path=if (pages) "/" else window.location.pathname.trimEnd('/').ifEmpty{"/"}
    var lang by remember{mutableStateOf(runCatching { window.localStorage.getItem("mobimarkt_language") }.getOrNull()?.takeIf{it in Languages}?:if(window.navigator.language.startsWith("tr")) "tr" else "en")}
    val language: (String) -> Unit = {
        lang = it
        runCatching { window.localStorage.setItem("mobimarkt_language", it) }
    }
    var session by remember{mutableStateOf<JsonObject?>(null)}
    var loadError by remember{mutableStateOf("")}
    if (!pages) LaunchedEffect(Unit){
        runCatching{request("/api/console/session").jsonObject}.onSuccess{session=it}.onFailure{loadError=it.message.orEmpty()}
    }
    val activeView = view
    val langCode = lang
    SideEffect{
        document.documentElement?.setAttribute("lang",langCode)
        document.title=if(path=="/")"Mobimarkt — "+when(activeView) {
            "#planner" -> label("Dashboard",lang)
            "#apps" -> label("Projects",lang)
            else -> "Console"
        } else "Mobimarkt | "+label(when(path){
            "/pricing"->"Pricing";"/mobile"->"Mobile";"/docs"->"Documentation";"/status"->"Store readiness";else->"Release workspace"
        },lang)
    }
    CompositionLocalProvider(Locale provides lang){
        if (path == "/" || path == "/sign-in" || path == "/register") {
            if (path == "/" && view in setOf("#apps","#planner")) LocalDashboard(pages, language, view == "#apps")
            else Welcome(pages, session, language, loadError)
            return@CompositionLocalProvider
        }
        HeaderBar(session,lang,language)
        Main({id("main");classes(if(path.startsWith("/w/"))"workspace-main" else "site-main")}){
            if(loadError.isNotBlank())Message(loadError,true)
            when {
                path.startsWith("/w/")->Workspace(path,session)
                path=="/pricing"->Pricing(session)
                path=="/mobile"->Mobile()
                path=="/mobile/connect"->ConnectPhone(session)
                path=="/docs"||path=="/status"->Docs(path=="/status")
                path=="/workspace"->WorkspacePicker(session)
                path=="/demo"->DemoEntry(session)
                else->Home(session?.flag("demoAvailable")==true)
            }
        }
        Footer()
    }
}

@Composable private fun HeaderBar(session:JsonObject?,lang:String,change:(String)->Unit){
    Header({classes("top")}){
        Div({classes("wrap","top-row")}){
            A(href="/",attrs={classes("brand");attr("aria-label","Mobimarkt home")}){
                Img(src="/brand/mobimarkt-mark.png",alt="",attrs={attr("width","32");attr("height","32")});Text("Mobimarkt")
            }
            Nav(attrs={attr("aria-label","Primary navigation")}){
                listOf("/about#workflow" to "Workflow","/status" to "App stores","/pricing" to "Pricing","/mobile" to "Mobile","/docs" to "Documentation").forEach{(href,key)->A(href=href){Text(t(key))}}
            }
            RowClass("header-actions"){
                Choices("Language",lang,Languages.toList(),change)
                if(session?.string("name").orEmpty().isNotEmpty())Cta("Open workspace","/workspace")
                else Cta("Sign in","/sign-in","secondary")
            }
        }
    }
}
@Composable private fun Footer(){
    Footer(attrs={classes("footer")}){
        RowClass("wrap footer-row"){
            Span({classes("bold")}){Text("Mobimarkt")}
            RowClass{A(href="/pricing"){Text(t("Pricing"))};A(href="/docs"){Text(t("Documentation"))};A(href="/status"){Text(t("Store readiness"))}}
            Span{Text("© Mobimarkt")}
        }
    }
}

@Composable private fun Home(demo:Boolean){
    Section({classes("hero-shell")}){
        Div({classes("wrap","hero-grid")}){
            Div{
                Span({classes("eyebrow")}){Text(t("Mobile releases"))}
                H1{Text(t("Ship once."));Br();Em{Text(t("Go everywhere."))}}
                P({classes("lead")}){Text(t("Manage signed builds, localized listings and review status across eight app stores from one workspace."))}
                RowClass {Cta(if(demo)"Explore the demo" else "Open workspace",if(demo)"/demo" else "/workspace");Cta("Read the docs","/docs","secondary")}
            }
            Div({classes("diagram","card")}){
                RowClass("diagram-label"){Span({classes("bold")}){Text("Mobimarkt")};Span{Text(t("Release workspace"))}}
                Div({classes("diagram-flow")}){
                    RowClass("file-row"){listOf("app.aab","app.apk","app.ipa").forEach{Code{Text(it)}}}
                    Div({classes("diagram-center")}){Img(src="/brand/mobimarkt-mark.png",alt="",attrs={attr("width","52");attr("height","52")});Span({classes("bold")}){Text("Mobimarkt")}}
                    RowClass("diagram-stores"){StoreCatalog.take(4).forEach{Span{Text(it.name)}}}
                }
            }
        }
    }
    Section({classes("store-band")}){
        Div({classes("wrap","store-grid")}){
            StoreCatalog.forEach{store->A(href="/status#"+store.id,attrs={classes("store-card")}){Span{Text(store.name)};Small{Text(store.platform)}}}
        }
    }
    Section({classes("wrap","section");id("workflow")}){
        H2{Text(t("One release plan. Every target in view."))}
        Div({classes("grid","three")}){
            listOf("Prepare builds and listings" to "Signed packages, locale-specific copy and existing app captures.",
                "Preflight and approve" to "Versioned release plans with per-target constraints and approval history.",
                "Track store outcomes" to "See submissions, manual actions and retryable failures in one place.").forEach{(key,description)->
                Article({classes("card")}){H3{Text(t(key))};P{Text(description)}}
            }
        }
    }
    Section({classes("feature-band")}){
        Div({classes("wrap","section","feature-layout")}){
            Div{Span({classes("eyebrow")}){Text(t("Screenshot studio"))};H2{Text(t("Store-ready layouts for every screen."))};P{Text(t("Start with your app capture and use your own AI key to create the surrounding artwork."))};Cta("Read the docs","/docs#screenshots","secondary")}
            Div({classes("feature-cards")}){
                listOf("Phone","Tablet","Desktop","TV","Watch","Headset").forEach{item->Span{Text(item)}}
            }
        }
    }
}
@Composable private fun Pricing(session:JsonObject?){
    val lang=Locale.current
    var cadence by remember{mutableStateOf("month")}
    var currency by remember{mutableStateOf("")}
    var availability by remember{mutableStateOf(empty)}
    LaunchedEffect(Unit){availability=runCatching{request("/api/console/pricing").jsonObject}.getOrDefault(empty)}
    val browserRegion=window.navigator.language.substringAfterLast('-',"").uppercase()
    val current=currency.ifBlank{session?.string("currency")?.takeIf{it.isNotBlank()}?:marketCurrency(browserRegion)}
    val rate=MarketPrices.firstOrNull{it.currency==current}?:MarketPrices.first()
    Section({classes("wrap","section","pricing")}){
        Span({classes("eyebrow")}){Text(t("Pricing"))}
        H1{Text(t("Plans for every release team"))}
        P({classes("lead")}){Text(t("Choose a billing period and currency."))}
        RowClass("pricing-controls"){
            Choices("Billing period",cadence,listOf("month" to t("Monthly"),"year" to t("Yearly"))){cadence=it}
            Choices("Currency",rate.currency,MarketPrices.map{it.currency to it.currency}){currency=it}
        }
        Div({classes("grid","three")}){
            listOf("free","solo","team").forEach{plan->
                Article({classes("card","plan");if(plan=="solo")classes("highlight")}){
                    H2{Text(if(plan=="free")t("Free") else plan.replaceFirstChar{it.uppercase()})}
                    val amount=rate.amount(plan,cadence)?:0
                    Span({classes("amount","bold")}){Text(formatMoney(amount,rate.currency,lang))}
                    Small{Text(t(if(cadence=="month")"per month" else "per year"))}
                    P{Text(when(plan){"solo"->"For independent mobile developers.";"team"->"For teams coordinating multiple releases.";else->"Explore the release workflow."})}
                    val sku="$plan.$cadence.${rate.currency}"
                    if(plan=="free")Cta("Start free","/workspace","secondary")
                    else {
                        Cta("Choose plan","/workspace?plan=$plan&cadence=$cadence&currency=${rate.currency}")
                        if(sku !in availability.strings("available"))Small({classes("muted")}){Text(t("Checkout is not yet available for this currency."))}
                    }
                }
            }
        }
        P({classes("muted")}){Text(t("Provider API usage is billed by your AI provider."))}
    }
}
internal fun formatMoney(cents:Int,currency:String,lang:String):String {
    val options = js("({style:'currency',maximumFractionDigits:2,minimumFractionDigits:0})")
    options.currency = currency
    val intl = js("Intl")
    val formatter = intl.NumberFormat(lang, options)
    return formatter.format(cents / 100.0) as String
}
@Composable private fun Mobile(){
    Section({classes("wrap","section")}){
        Span({classes("eyebrow")}){Text("Android · iOS")}
        H1{Text("Mobimarkt · "+t("Mobile"))}
        P({classes("lead")}){Text(t("Follow releases, edit listing text and submit approved plans from your phone."))}
        RowClass{Cta("Connect your phone","/mobile/connect");Cta("Read the docs","/docs","secondary")}
    }
}
@Composable private fun Docs(status:Boolean){
    Section({classes("wrap","section")}){
        H1{Text(t(if(status)"Store readiness" else "Documentation"))}
        P({classes("lead")}){Text(t("See store capabilities and the work required before a live release."))}
        if(!status)Article({classes("card","spaced");id("screenshots")}){
            H2{Text(t("Screenshot studio"))}
            P{Text(t("Start with your app capture and use your own AI key to create the surrounding artwork."))}
            A(href="https://support.google.com/googleplay/android-developer/answer/9866151"){Text("Google Play screenshot requirements")}
            Br();A(href="https://developer.apple.com/help/app-store-connect/reference/app-information/screenshot-specifications/"){Text("Apple screenshot specifications")}
        }
        Div({classes("grid","three")}){
            StoreCatalog.forEach{store->Article({classes("card");id(store.id)}){
                H3{Text(store.name)};P{Text(store.stage)};A(href=store.console){Text("Official console ↗")}
            }}
        }
    }
}
@Composable private fun DemoEntry(session:JsonObject?){
    Div({classes("wrap","section","center-card")}){
        Article({classes("card","auth")}){
            H1{buttonText("Open demo")}
            P{buttonText("Explore release and screenshot flows with simulated providers.")}
            if(session?.flag("demoAvailable")==true){
                Form(attrs={attr("method","post");attr("action","/auth/demo")}){
                    Button(attrs={classes("btn","primary");type(ButtonType.Submit)}){buttonText("Open demo")}
                }
            }else if(session!=null) Message(t("Demo is disabled on this instance."))
        }
    }
}

@Composable private fun WorkspacePicker(session:JsonObject?){
    val state=actions()
    var name by remember{mutableStateOf("")}
    Div({classes("wrap","section","center-card")}){
        Article({classes("card","auth")}){
            H1{Text(t("Choose a workspace"))}
            if(session==null)P{buttonText("Loading")}
            else if(session.string("name").isEmpty()){
                Cta("Sign in","/sign-in")
                if (session.flag("oidcAvailable")) Cta(local("Create account", "Hesap oluştur"),"/register","secondary")
                if(session.flag("demoAvailable"))Cta("Open demo","/demo","secondary")
            }else{
                if (!session.flag("demo")) {
                    P { Text(session.string("email")) }
                    Small { Text(local("Signed in with two factors", "İki faktörle giriş yapıldı")) }
                }
                session.items("workspaces").sortedByDescending { it.string("slug") == session.string("home") }.forEach{workspace->
                    Cta(workspace.string("name"),"/w/"+workspace.string("slug")+
                        if(window.location.search.startsWith("?plan="))"/billing"+window.location.search else "")
                }
                Field("Workspace name",name){name=it}
                WorkButton("Create workspace",!state.busy&&name.isNotBlank()){
                    state.run{
                        val result=request("/api/console/workspaces","POST",payload("name" to name)).jsonObject
                        window.location.assign("/w/"+result.string("slug"))
                    }
                }
                SignOut()
            }
            Feedback(state)
        }
    }
}
@Composable private fun ConnectPhone(session:JsonObject?){
    val state=actions()
    val items=session?.items("workspaces").orEmpty()
    var org by remember{mutableStateOf("")}
    var code by remember{mutableStateOf("")}
    var done by remember{mutableStateOf(false)}
    val current=org.ifBlank{items.firstOrNull()?.string("id").orEmpty()}
    Div({classes("wrap","section","center-card")}){
        Article({classes("card","auth")}){
            H1{buttonText("Connect your phone")}
            when{
                done->P{Text(t("Device connected. Return to Mobimarkt."))}
                session==null->P{buttonText("Loading")}
                session.string("name").isEmpty()->Cta("Sign in","/sign-in?continue=mobile")
                items.isEmpty()->Cta("Create workspace","/workspace")
                else->{
                    Choices("Workspace",current,items.map{it.string("id") to it.string("name")}){org=it}
                    Field("Device code",code){code=it.take(9)}
                    WorkButton("Approve device",!state.busy&&code.length>=8){state.run{
                        request("/api/mobile/v1/pair/confirm","POST",payload("userCode" to code,"workspaceId" to current));done=true
                    }}
                }
            };Feedback(state)
        }
    }
}
