package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.*
import kotlinx.browser.window
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import org.jetbrains.compose.web.attributes.*
import org.jetbrains.compose.web.dom.*

internal class Console(val org:String,val workspace:JsonObject,val refresh:suspend ()->Unit) {
    val url="/w/"+encode(org)
    val api="/api/console/workspaces/"+encode(org)
    val releases="/api/v1/organizations/"+encode(org)
    val provisions=workspace.string("currentRole")
    val canEdit=provisions in listOf("OWNER","ADMIN","DEVELOPER")
    val canApprove=provisions in listOf("OWNER","RELEASE_MANAGER")
    fun project(id:String)=workspace.items("projects").find{it.string("id")==id}
    fun files(id:String)=workspace.items("files").filter{it.string("projectId")==id}
}
@Composable internal fun Workspace(path:String,session:JsonObject?){
    val parts=path.split('/').filter{it.isNotEmpty()}
    val slug=parts.getOrElse(1){""}
    var workspace by remember(slug){mutableStateOf<JsonObject?>(null)}
    val state=actions()
    val refresh:suspend ()->Unit={workspace=request("/api/console/workspaces/"+encode(slug)).jsonObject}
    LaunchedEffect(slug,session){if(session?.string("name").orEmpty().isNotBlank())state.run(job=refresh)}
    if(workspace==null){
        Div({classes("wrap","section")}){
            if(session==null) buttonText("Loading")
            else if(session.string("name").isEmpty()){
                Cta("Sign in","/sign-in")
            }
            else Feedback(state)
        }
        return
    }
    val data=Console(slug,workspace!!,refresh)
    val area=parts.getOrElse(2){"overview"}
    Div({classes("workspace","wrap")}){
        Aside({classes("side","card")}){
            Small{Text(if(workspace!!.flag("demo"))"DEMO WORKSPACE" else "WORKSPACE")}
            H3{Text(if (slug == session?.string("home") && session.obj("profile").string("type") != "company") local("Personal workspace", "Kişisel çalışma alanı") else workspace!!.string("name"))}
            if (!workspace!!.flag("demo")) Small { Text(session?.string("email").orEmpty()) }
            Nav{
                listOf("overview" to "Overview","projects" to "Projects","releases" to "Releases","connections" to "Connections","ai" to "AI provider keys",
                    "billing" to "Billing","automation" to "Automation").forEach{(route,label)->A(href=data.url+"/"+route,attrs={if(area==route)classes("active")}){Text(t(label))}}
            }
            SignOut()
        }
        Div({classes("workspace-body")}){
            when(area){
                "projects"->{
                    val project=parts.getOrNull(3)?.let(data::project)
                    if(project==null)Projects(data) else Project(data,project,parts.getOrElse(4){"overview"})
                }
                "releases"->{
                    val release=workspace!!.items("releases").find{it.string("id")==parts.getOrNull(3)}
                    if(release==null)Releases(data,null)else ReleaseDetail(data,release)
                }
                "connections"->Connections(data)
                "ai"->AiKeys(data)
                "billing"->Billing(data)
                "automation"->Automation(data)
                else->Overview(data)
            }
        }
    }
}

@Composable private fun Automation(data:Console){
    val state=actions()
    val projects=data.workspace.items("projects")
    var project by remember{mutableStateOf("")}
    var label by remember{mutableStateOf("")}
    var draft by remember{mutableStateOf(false)}
    var submit by remember{mutableStateOf(false)}
    var created by remember{mutableStateOf("")}
    val current=project.ifBlank{projects.firstOrNull()?.string("id").orEmpty()}
    H1{buttonText("Automation")}
    P{Text("The Kotlin CLI and MCP bridge use workspace-scoped automation tokens.")}
    if(data.provisions in listOf("OWNER","ADMIN")&&projects.isNotEmpty())Article({classes("card","editor","spaced")}){
        Choices("Projects",current,projects.map{it.string("id") to it.string("name")}){project=it}
        Field("Token label",label){label=it}
        Label(attrs={classes("checkbox")}){Input(InputType.Checkbox,attrs={checked(draft);onInput{draft=it.value}});Text("Draft and upload")}
        if(data.provisions=="OWNER")Label(attrs={classes("checkbox")}){
            Input(InputType.Checkbox,attrs={checked(submit);onInput{submit=it.value}});Text("Queue approved plans")
        }
        WorkButton("Create token",!state.busy&&label.isNotBlank()){state.run {
            val result=request(data.api+"/automation","POST",buildJsonObject{
                put("projectId",current);put("label",label);put("scopes",JsonArray(buildList{
                    add(JsonPrimitive("read"));if(draft)add(JsonPrimitive("draft"));if(submit)add(JsonPrimitive("submit"))
                }))
            }).jsonObject
            created=result.string("token");data.refresh()
        }}
        if(created.isNotBlank()){P{Text("Copy this token now. The full value is shown once.")};Code{Text(created)}}
        Feedback(state)
    }
    data.workspace.items("apiClients").forEach{token->
        Article({classes("card","release-row","spaced")}){
            Span({classes("bold")}){Text(token.string("label")+" · …"+token.string("suffix"))}
            WorkButton("Revoke",!state.busy,"secondary"){
                state.run("Token revoked."){request(data.api+"/automation/"+token.string("id"),"DELETE");created="";data.refresh()}
            }
        }
    }
}
@Composable private fun Overview(data:Console){
    H1{buttonText("Release workspace")}
    if(data.workspace.flag("demo"))Message("Demo data. Store submissions and AI backgrounds are simulated.")
    Div({classes("grid","three")}){
        listOf("Projects" to data.workspace.items("projects").size,"Releases" to data.workspace.items("releases").size,"Connections" to data.workspace.items("connections").size).forEach{(name,count)->
            Article({classes("card","stat")}){Small{Text(t(name))};Span({classes("bold")}){Text(count.toString())}}
        }
    }
    H2{buttonText("Releases")}
    data.workspace.items("releases").take(4).forEach{ReleasesRow(data,it)}
    if(data.workspace.items("releases").isEmpty())Message(t("No releases yet"))
    RowClass{Cta("Projects",data.url+"/projects");Cta("AI provider keys",data.url+"/ai","secondary")}
}

@Composable private fun Projects(data:Console){
    val state=actions()
    var name by remember{mutableStateOf("")};var android by remember{mutableStateOf("")}
    var ios by remember{mutableStateOf("")};var locale by remember{mutableStateOf("en-US")}
    var creating by remember{mutableStateOf(false)}
    Div({classes("hub-heading")}) {
        H1{Text(local("All apps","Tüm uygulamalar"))}
        if(data.canEdit) WorkButton("New project",kind="secondary"){creating=!creating}
    }
    if (data.workspace.flag("demo")) Message(local("Demo workspace · Store statuses and actions are simulated.",
        "Demo çalışma alanı · Mağaza durumları ve işlemleri simüle edilir."))
    InventoryRefresh(data)
    if (data.workspace.items("projects").isEmpty()) P {
        Text(local("Create your first project to edit store listings and track releases.",
            "Mağaza girişlerini düzenlemek ve yayınları takip etmek için ilk projenizi oluşturun."))
    }
    if(creating)Article({classes("card","spaced","editor")}){
        H2{buttonText("New project")}
        Field("Project name",name){name=it};Field("Android package",android){android=it}
        Field("iOS bundle ID",ios){ios=it};Field("Default listing locale",locale){locale=it}
        WorkButton("Create",!state.busy&&name.isNotBlank()&&(android.isNotBlank()||ios.isNotBlank())){
            state.run("Project created.") {
                val project=request(data.releases+"/projects","POST",payload("name" to name,"android" to android,"ios" to ios,"locale" to locale)).jsonObject
                window.location.assign(data.url+"/projects/"+project.string("id"))
            }
        };Feedback(state)
    }
    WorkspaceInventory(data)
    Div({classes("hub-bottom")}) {
        Section({classes("package-card")}) {
            H2{buttonText("Connections")}
            P{Text(local("Link a developer account or import a list of apps. Unknown means the store has not reported a status.",
                "Geliştirici hesabı bağlayın veya uygulama listesini içe aktarın. Bilinmiyor durumunda mağazadan yayın bilgisi alınmamıştır."))}
            Cta("Connections",data.url+"/connections","secondary")
        }
        StoreDirectory()
    }
}
@Composable private fun Project(data:Console,project:JsonObject,page:String){
    val id=project.string("id")
    val prefix=data.url+"/projects/"+id
    H1{Text(project.string("name"))}
    Nav(attrs={classes("tab-list")}){
        listOf("overview" to "Overview","publishing" to "Publishing dashboard","listing" to "Listing","media" to "Builds and media","screenshots" to "Screenshot studio",
            "releases" to "Releases","stores" to "Store mapping").forEach{(path,label)->A(href="$prefix/$path",attrs={if(path==page)classes("active")}){Text(t(label))}}
    }
    when(page){
        "publishing"->ProjectDashboard(data,project)
        "listing"->ListingEditor(data,project)
        "media"->Media(data,project)
        "screenshots"->ScreenshotStudio(data,project)
        "releases"->Releases(data,project)
        "stores"->Mapping(data,project)
        else->Div({classes("card","spaced")}){
            P{Text(t("Android package")+": "+project.string("android").ifBlank{"—"})}
            P{Text(t("iOS bundle ID")+": "+project.string("ios").ifBlank{"—"})}
            P{Text(t("Default listing locale")+": "+project.string("locale"))}
            if (data.canEdit) FormatPreview(project.obj("storeApps").keys) { store ->
                window.location.assign("$prefix/stores#" + store.id)
            }
        }
    }
}
private fun restoreSelect(value: String) {
    (kotlinx.browser.document.activeElement as? org.w3c.dom.HTMLSelectElement)?.value = value
}
@Composable private fun ListingEditor(data:Console,project:JsonObject){
    val state=actions();val id=project.string("id")
    var locale by remember{mutableStateOf(project.string("locale"))}
    var store by remember{mutableStateOf(window.location.hash.removePrefix("#").takeIf { key -> StoreCatalog.any { it.id==key } }.orEmpty())}
    var newLocale by remember{mutableStateOf("")}
    val listings=project.obj("listing")
    val shared=listings.obj(locale)
    val fields=linkedMapOf("title" to "App title","summary" to "Short description","description" to "Full description","notes" to "Release notes",
        "subtitle" to "Subtitle","keywords" to "Keywords","support" to "Support URL","privacy" to "Privacy policy URL")
    var values by remember(locale,store,project.number("revision")){mutableStateOf(fields.keys.associateWith{
        if(store.isBlank())shared.string(it) else project.obj("overrides").obj("$store/$locale").string(it)
    })}
    val saved = fields.keys.associateWith {
        if (store.isBlank()) shared.string(it) else project.obj("overrides").obj("$store/$locale").string(it)
    }
    val dirty = saved != values
    val warning = local("Discard unsaved changes to this listing?","Bu mağaza girişindeki kaydedilmemiş değişiklikler silinsin mi?")
    DisposableEffect(dirty) {
        val handler: (org.w3c.dom.events.Event) -> Unit = { it.preventDefault(); it.asDynamic().returnValue = true }
        if (dirty) window.addEventListener("beforeunload", handler)
        onDispose { window.removeEventListener("beforeunload", handler) }
    }
    Article({classes("card","editor")}) {
        if (dirty) Small { Text(local("Unsaved changes","Kaydedilmemiş değişiklikler")) }
        Choices("Listing locale",locale,listings.keys.map{it to it}){ if (!state.busy && (!dirty || window.confirm(warning))) locale=it else restoreSelect(locale) }
        Choices("Store",store,listOf("" to local("Shared listing","Ortak mağaza girişi"))+StoreCatalog.map{it.id to it.name}){ if (!state.busy && (!dirty || window.confirm(warning))) store=it else restoreSelect(store) }
        if (store.isNotEmpty()) P {
            Text(local("Empty fields use the shared listing shown below.","Boş alanlarda aşağıdaki ortak mağaza metinleri kullanılır."))
        }
        fields.forEach{(key,label)->
            if(key in listOf("description","summary","notes"))MultiField(label,values[key].orEmpty()){values=values+(key to it)}
            else Field(label,values[key].orEmpty()){values=values+(key to it)}
            if (store.isNotEmpty() && values[key].isNullOrBlank() && shared.string(key).isNotBlank()) {
                Small({ classes("inherited-text") }) { Text(shared.string(key)) }
            }
        }
        if(data.canEdit) WorkButton("Save",!state.busy){state.run("Listing saved.") {
            val body=buildJsonObject{
                put("locale",locale)
                if(store.isBlank())put("fields",JsonObject(values.mapValues{JsonPrimitive(it.value)}))
                else{put("store",store);put("overrides",JsonObject(values.filterValues{it.isNotBlank()}.mapValues{JsonPrimitive(it.value)}))}
            }
            request(data.releases+"/projects/$id/listing","PUT",body,project.number("revision"));data.refresh()
        }}
        Feedback(state)
    }
    if(data.canEdit) Article({classes("card","editor","spaced")}){
        Field("New locale",newLocale){newLocale=it}
        WorkButton("Create",!state.busy&&!dirty&&newLocale.isNotBlank()&&listings.keys.none { it.equals(newLocale.trim(),ignoreCase=true) }){state.run("Locale added.") {
            request(data.releases+"/projects/$id/listing","PUT",buildJsonObject{put("locale",newLocale);put("fields",empty)},project.number("revision"));data.refresh()
        }}
    }
}
@Composable internal fun Upload(data:Console,project:JsonObject,images:Boolean,state:ActionState,after:(JsonObject)->Unit={}){
    val title=t(if(images)"Upload capture" else "Upload file")
    Label(attrs={classes("field","upload")}){
        Span{Text(title)}
        Input(InputType.File,attrs={
            accept(if(images)"image/png,image/jpeg" else ".apk,.aab,.ipa,.png,.jpg,.jpeg")
            attr("aria-label",title)
            if(state.busy)disabled()
            onChange{event->
                val file=event.target.files?.item(0)
                if(file!=null)state.run("File saved.") {
                    val added=request(data.api+"/projects/"+project.string("id")+"/files?name="+encode(file.name),"POST",raw=file).jsonObject
                    data.refresh();after(added)
                }
            }
        })
    }
}
@Composable private fun Media(data:Console,project:JsonObject){
    val state=actions();val id=project.string("id")
    var latest by remember { mutableStateOf("") }
    H2{buttonText("Builds and media")}
    if(data.canEdit)Upload(data,project,false,state) { latest = it.string("id") }
    val build = data.files(id).firstOrNull { it.string("id") == latest && it.string("kind") == "build" }
    if (build != null) {
        val known = project.obj("storeApps").keys
        val route = data.url + "/projects/" + id + "/releases?build=" + encode(latest)
        Cta("New release",route)
        StoreSuggestions(build.string("format"),known) { target -> window.location.assign(route + "#" + target.id) }
    }
    Feedback(state)
    Div({classes("grid","three","spaced")}){
        data.files(id).forEach{file->
            Article({classes("card")}){
                val href=data.api+"/files/"+file.string("id")+"/content"
                if(file.string("kind")=="asset")Img(src=href,alt=file.string("name"),attrs={classes("asset-thumb")})
                H3{Text(file.string("name"))}
                Small{Text(file.string("inspection"))}
                if(file.string("inspection")!="DEMO_FIXTURE")Cta("Download",href,"secondary")
            }
        }
    }
}
@Composable private fun Mapping(data:Console,project:JsonObject){
    val state=actions();Feedback(state)
    val focus = window.location.hash.removePrefix("#")
    Div({classes("grid","three")}){
        StoreCatalog.sortedBy { it.id != focus }.forEach{store->
            val mapped = project.obj("storeApps").string(store.id)
            val projectIdentifier = project.string(if (store.platform == "iOS") "ios" else "android")
            val revision = project.number("revision")
            val endpoint = data.releases + "/projects/" + project.string("id") + "/store-apps"
            var appId by remember(store.id,revision){mutableStateOf(mapped)}
            var setup by remember(store.id,revision){mutableStateOf(empty)}
            Article({classes("card","editor")}){
                H3{Text(store.name)}
                if (data.canEdit && mapped.isEmpty() && projectIdentifier.isNotEmpty() && setup.isEmpty()) {
                    WorkButton("Set up app record", !state.busy, kind = "secondary") {
                        state.run {
                            setup = request(endpoint, "POST", payload("store" to store.id, "appId" to "", "mode" to "CREATE"), revision)
                                .jsonObject.obj("manual")
                        }
                    }
                }
                if (setup.isNotEmpty()) {
                    P { Text(t(setup.string("reason"))) }
                    Code { Text(setup.string("identifier")) }
                    Ol {
                        setup.strings("steps").forEach { step -> Li { Text(t(step)) } }
                    }
                }
                if (projectIdentifier.isEmpty()) Small { Text(local("Missing platform identifier","Platform kimliği eksik")) }
                Field("Provider app ID",appId){appId=it}
                if(data.canEdit)WorkButton("Save",!state.busy && (appId.isBlank() || projectIdentifier.isNotEmpty()),kind="secondary"){state.run("Store mapping saved.") {
                    request(endpoint,"POST",payload("store" to store.id,"appId" to appId),revision);data.refresh()
                }}
                A(href=setup.string("console").ifBlank{store.console}){Text(t("Official console") + " ↗")}
            }
        }
    }
}
@Composable private fun Connections(data:Console){
    val state=actions();H1{buttonText("Connections")};Feedback(state)
    AccountNotice()
    Div({classes("grid","three")}){
        StoreCatalog.forEach{store->
            val connected=data.workspace.items("connections").find{it.string("store")==store.id}
            var input by remember(store.id){mutableStateOf(connected?.string("label")?:store.name)}
            Article({classes("card","editor")}){
                H3{Text(store.name)}
                FeeTag(store)
                Small { Text(when {
                    store.id in data.workspace.strings("inventoryReaders") -> local("API inventory configured", "API ile liste okuma yapılandırıldı")
                    else -> local("Manual inventory", "Elle liste aktarımı")
                }) }
                Small { Text(when (store.id) {
                    "GOOGLE_PLAY" -> local("Build upload and track updates require verified access.", "Paket ve kanal güncellemeleri için doğrulanmış erişim gerekir.")
                    "APPLE_APP_STORE" -> local("TestFlight and review require a processed build and verified access.", "TestFlight ve inceleme için işlenmiş paket ve doğrulanmış erişim gerekir.")
                    "SAMSUNG_GALAXY" -> local("Review requires a prepared binary and verified access.", "İnceleme için hazırlanmış paket ve doğrulanmış erişim gerekir.")
                    else -> local("Submit in the official console.", "Gönderimi resmî konsolda yapın.")
                }) }
                ConnectionGuide(store)
                if(data.provisions in listOf("OWNER","ADMIN")){
                    Field("Account label",input){input=it}
                    WorkButton("Save",!state.busy,kind="secondary"){state.run("Account reference saved.") {
                        request(data.api+"/connections","POST",payload("store" to store.id,"label" to input));data.refresh()
                    }}
                }
                if (connected != null) ImportPanel(data,store)
                A(href=store.console){Text(t("Official console") + " ↗")}
            }
        }
    }
}
@Composable private fun Releases(data:Console,project:JsonObject?){
    H2{buttonText("Releases")}
    if(project!=null) {
        ChannelSummary(data,project)
        if(data.canEdit)DraftForm(data,project)
    }
    val records=data.workspace.items("releases").filter{project==null||it.string("projectId")==project.string("id")}
    records.forEach{ReleasesRow(data,it)}
    if(records.isEmpty())Message(t("No releases yet"))
}
@Composable private fun ReleasesRow(data:Console,item:JsonObject){
    Article({classes("card","release-row","spaced")}){
        A(href=data.url+"/releases/"+item.string("id")){Span({classes("bold")}){Text("v"+item.string("version"))}}
        Small{Text(item.items("targets").joinToString(" · "){it.string("state").replace('_',' ')})}
    }
}
@Composable private fun ReleaseDetail(data:Console,release:JsonObject){
    val state=actions()
    val id=release.string("id");val route=data.releases+"/releases/"+id
    val plan=release.obj("plan")
    val eligible=release.items("targets").filter{it.string("state")=="APPROVED"}
    if (data.canEdit && release.string("operationId").isBlank()) {
        data.project(release.string("projectId"))?.let { DraftForm(data,it,release) }
    }
    var excluded by remember(plan.string("id")){mutableStateOf(false)}
    var production by remember(plan.string("id")){mutableStateOf(false)}
    val requestId = remember(plan.string("id")) { unique() }
    val pending = release.items("targets").any { it.string("state") in listOf("QUEUED","DISPATCHING") }
    LaunchedEffect(id,pending) {
        while (pending) {
            delay(5000)
            if (!state.busy) state.run(job=data.refresh)
        }
    }
    val includesProduction = eligible.any { it.string("track") == "production" }
    H1{Text(t("Releases")+" · "+release.string("version"))}
    if(release.string("notes").isNotBlank())P{Text(release.string("notes"))}
    RowClass{
        if(data.canEdit&&release.string("operationId").isEmpty())WorkButton("Run preflight",!state.busy){state.run("Preflight complete."){request(route+"/preflight","POST",empty);data.refresh()}}
        if(data.canApprove&&plan.isNotEmpty()&&plan.obj("approval").isEmpty()&&release.items("targets").any{it.string("state")=="READY_FOR_APPROVAL"})
            WorkButton("Approve plan",!state.busy){state.run("Plan approved."){request(route+"/plans/"+plan.string("id")+"/approve","POST",payload("planHash" to plan.string("hash")));data.refresh()}}
        WorkButton("Refresh",!state.busy,"secondary"){state.run(job=data.refresh)}
        Cta("Export report",data.api+"/releases/$id/report","secondary")
    }
    if(plan.isNotEmpty())Message(plan.string("hash"))
    if(data.canApprove&&eligible.isNotEmpty()&&release.string("operationId").isBlank()){
        val partial=eligible.size!=release.items("targets").size
        if(partial)Label{
            Input(InputType.Checkbox,attrs={checked(excluded);onInput{excluded=it.value}})
            Text(" I acknowledge the excluded targets.")
        }
        if (includesProduction) Label {
            Input(InputType.Checkbox,attrs={checked(production);onInput{production=it.value}})
            Text(local(" I confirm submission to production for the approved stores.", " Onaylı mağazaların üretim kanalına gönderimi onaylıyorum."))
        }
        WorkButton("Queue approved targets",!state.busy&&(!partial||excluded)&&(!includesProduction||production)){state.run("Release accepted for processing.") {
            request(route+"/deploy","POST",buildJsonObject{
                put("planId",plan.string("id"));put("planHash",plan.string("hash"));put("partial",excluded);put("confirmProduction",production)
                put("targetIds",JsonArray(eligible.map{JsonPrimitive(it.string("id"))}))
            },requestKey=requestId);data.refresh()
        }}
    }
    Feedback(state)
    Div({classes("grid","three","spaced")}){
        release.items("targets").forEach{target->
            val store=StoreCatalog.find{it.id==target.string("store")}
            val targetPlan=plan.items("targets").find{it.string("store")==target.string("store")}
            Article({classes("card","release-target")}){
                H3{Text(store?.name?:target.string("store"))};Small{Text(target.string("track")+" · "+target.string("state").replace('_',' '))}
                if (targetPlan != null) {
                    P { Text(when (targetPlan.string("mode")) {
                        "API" -> local("Authorized API operation","Yetkilendirilmiş API işlemi")
                        "SIMULATED" -> local("Simulation","Simülasyon")
                        else -> local("Manual submission","Elle gönderim")
                    }) }
                    val labels = mapOf("account" to t("Account label"), "appId" to t("Provider app ID"),
                        "destination" to local("Destination","Hedef"), "build" to local("File","Dosya"),
                        "versionCode" to local("Build number","Derleme numarası"), "sha256" to "SHA-256",
                        "accountId" to local("Account ID","Hesap kimliği"), "appleBuild" to "Apple build",
                        "appleDestination" to local("Group or review ID","Grup veya inceleme kimliği"),
                        "galaxyBinary" to "Galaxy binary", "evidenceId" to local("Verification ID","Doğrulama kimliği"))
                    listOf("account","appId","destination","build","versionCode","sha256").forEach { field ->
                        targetPlan.string(field).takeIf { it.isNotBlank() }?.let { value ->
                            Small { Text(labels.getValue(field)+" · "+value) }
                        }
                    }
                    val auth = targetPlan.obj("authorization")
                    listOf("accountId","appleBuild","appleDestination","galaxyBinary","evidenceId").forEach { field ->
                        auth.string(field).takeIf { it.isNotBlank() }?.let { value -> Small { Text(labels.getValue(field)+" · "+value) } }
                    }
                    if ("previousCodes" in auth) Small { Text(local("Previous builds","Önceki paketler") + " · " +
                        auth.strings("previousCodes").joinToString().ifEmpty { "—" }) }
                    targetPlan.strings("operations").forEach { P { Text(it) } }
                    targetPlan.strings("issues").filterNot { it == target.string("note") }.forEach { P { Text(it) } }
                    if (targetPlan.items("diff").isNotEmpty()) TagElement<org.w3c.dom.HTMLElement>("details", {}) {
                        TagElement<org.w3c.dom.HTMLElement>("summary", {}) { Text(local("Listing for manual entry", "Elle aktarılacak mağaza metinleri")) }
                        targetPlan.items("diff").forEach { field ->
                            Small { Text(field.string("locale") + " · " + field.string("field")) }
                            P { Text(field.string("value")) }
                        }
                    }
                }
                if (target.string("providerReference").isNotBlank()) Code { Text(target.string("providerReference")) }
                if(store!=null && !data.workspace.flag("demo"))External(store.console,t("Official console"))
                P{Text(target.string("note"))}
                targetPlan?.strings("manual")?.forEach{P{Text(it)}}
                if (target.flag("acknowledged")) Small { Text(local("Manual check recorded. Store outcome unverified.",
                    "Elle kontrol kaydedildi. Mağaza sonucu doğrulanmadı.")) }
                if (target.string("state") == "QUEUED" && data.canApprove)
                    WorkButton(local("Cancel queued target","Sıradaki hedefi iptal et"),!state.busy,"secondary") {
                        state.run { request(route+"/targets/"+target.string("id")+"/cancel","POST",empty);data.refresh() }
                    }
                if (target.string("state") == "MANUAL_ACTION_REQUIRED" && data.canApprove && !target.flag("acknowledged"))
                    WorkButton(local("Record manual check","Elle kontrolü kaydet"),!state.busy,"secondary") {
                        state.run { request(route+"/targets/"+target.string("id")+"/attest","POST",empty);data.refresh() }
                    }
                if(target.string("state")=="RETRY_WAIT"&&data.canApprove)WorkButton("Retry target",!state.busy,"secondary"){
                    state.run("Retry queued."){request(route+"/targets/"+target.string("id")+"/retry","POST",empty);data.refresh()}
                }
            }
        }
    }
}
