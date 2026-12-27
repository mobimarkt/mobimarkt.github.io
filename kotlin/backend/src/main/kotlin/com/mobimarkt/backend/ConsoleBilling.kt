package com.mobimarkt.backend

import com.mobimarkt.contracts.MarketPrices
import java.net.URI
import java.net.http.HttpRequest
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class CheckoutInput(val plan:String,val cadence:String,val currency:String)
internal class ConsoleBilling(private val console:ConsoleData,private val settings:Settings){
    private val secret=System.getenv("MOBIMARKT_STRIPE_SECRET_KEY")
    private val webhookKey=System.getenv("MOBIMARKT_STRIPE_WEBHOOK_SECRET")
    private val live=System.getenv("MOBIMARKT_STRIPE_LIVE")=="1"
    private val prices by lazy {
        System.getenv("MOBIMARKT_STRIPE_PRICES")?.let{codec.parseToJsonElement(it).jsonObject}?:JsonObject(emptyMap())
    }
    val configuredCookies get()=!secret.isNullOrBlank()&&!webhookKey.isNullOrBlank()&&prices.isNotEmpty()&&
        (if(live)secret.startsWith("sk_live_") else secret.startsWith("sk_test_"))&&settings.origin.startsWith("https://")
    fun pricing(currency:String?)=buildJsonObject{
        put("currency",currency?:"USD");put("checkout",configuredCookies);put("testMode",!live)
        put("available",JsonArray(if(configuredCookies)prices.keys.sorted().map(::JsonPrimitive) else emptyList()))
    }
    fun account(cookie:String?,slug:String)=console.access(cookie,slug){db,org,_->
        val record=db.query("SELECT plan,currency,cadence,status FROM billing_workspaces WHERE org_id=?",checkedUuid(org.text("id"))){
            buildJsonObject{
                put("plan",it.getString("plan")?:"free");put("currency",it.getString("currency"))
                put("cadence",it.getString("cadence"));put("status",it.getString("status"))
            }
        }.firstOrNull()
        record?:buildJsonObject{put("plan","free");put("status","none")}
    }
    fun checkout(cookie:String?,slug:String,input:CheckoutInput):String{
        demand(configuredCookies,503,"BILLING_NOT_CONFIGURED","Checkout is available after merchant activation.")
        val code=input.currency.uppercase()
        val amount=MarketPrices.find{it.currency==code}?.amount(input.plan,input.cadence)
            ?:throw Problem(422,"PLAN_UNAVAILABLE","Select an available plan and currency.")
        val sku="${input.plan}.${input.cadence}.$code"
        val price=prices.value(sku)?.takeIf{Regex("^price_[A-Za-z0-9]+$").matches(it)}
            ?:throw Problem(422,"PLAN_UNAVAILABLE","Checkout is not available for this plan in the selected currency.")
        data class Reservation(val org:UUID,val email:String,val customer:String?,val attempt:String,val existing:String?)
        val reserved=console.access(cookie,slug,lock=true){db,org,actor->
            demand(actor.role=="OWNER"&&!actor.demo,403,"OWNER_REQUIRED","A signed-in workspace owner is required.")
            db.limits("billing-checkout:"+actor.subject,12,300)
            val orgId=checkedUuid(org.text("id"))
            val account=db.query("SELECT customer_id,status FROM billing_workspaces WHERE org_id=?",orgId){it.getString("customer_id") to it.getString("status")}.firstOrNull()
            demand(account?.second !in setOf("active","trialing","past_due","unpaid","paused","incomplete"),
                409,"SUBSCRIPTION_EXISTS","Manage the existing subscription in the billing portal.")
            val pending=db.query("SELECT attempt,url FROM workspace_billing_checkout WHERE org_id=? AND expires>now()",orgId){it.getString("attempt") to it.getString("url")}.firstOrNull()
            if(pending!=null){
                demand(pending.first.startsWith("$sku:"),409,"CHECKOUT_PENDING","An existing checkout is open. Finish it before selecting a different price.")
                Reservation(orgId,db.browser(cookie,settings).email,account?.first,pending.first,pending.second)
            }else{
                val attempt=sku+":"+UUID.randomUUID()
                db.execute("""INSERT INTO workspace_billing_checkout VALUES (?,?,NULL,now()+interval '30 minutes')
                    ON CONFLICT(org_id) DO UPDATE SET attempt=EXCLUDED.attempt,url=NULL,expires=EXCLUDED.expires""",orgId,attempt)
                Reservation(orgId,db.browser(cookie,settings).email,account?.first,attempt,null)
            }
        }
        reserved.existing?.let{return it}
        val info=stripe("/prices/$price")
        demand(info.flag("active")&&info.text("currency").uppercase()==code&&info.number("unit_amount")==amount&&
            info.obj("recurring").text("interval")==input.cadence&&info.obj("recurring").number("interval_count")==1,
            503,"BILLING_PRICE_MISMATCH","The merchant price differs from the displayed subscription.")
        val urlBase=settings.origin+"/w/$slug/billing"
        val metadata=mapOf("workspace" to reserved.org.toString(),"sku" to sku)
        val values=mapOf("mode" to "subscription","line_items[0][price]" to price,"line_items[0][quantity]" to "1",
            "client_reference_id" to reserved.org.toString(),"success_url" to (urlBase+"?checkout=received"),"cancel_url" to urlBase)+
            metadata.mapKeys{"metadata[${it.key}]"}+metadata.mapKeys{"subscription_data[metadata][${it.key}]"}+
            (reserved.customer?.let{mapOf("customer" to it)}?:reserved.email.takeIf{it.isNotBlank()}?.let{mapOf("customer_email" to it)}.orEmpty())
        val session=stripe("/checkout/sessions",values,"mobimarkt-checkout-"+digest(reserved.attempt))
        val location=safeStripeUrl(session.text("url"),"checkout.stripe.com")
        console.pg.transaction{it.execute("UPDATE workspace_billing_checkout SET url=? WHERE org_id=? AND attempt=?",location,reserved.org,reserved.attempt)}
        return location
    }
    fun portal(cookie:String?,slug:String):String{
        demand(configuredCookies,503,"BILLING_NOT_CONFIGURED","The billing portal is unavailable.")
        val customer=console.access(cookie,slug){db,org,actor->
            demand(actor.role=="OWNER"&&!actor.demo,403,"OWNER_REQUIRED","A workspace owner is required.")
            db.query("SELECT customer_id FROM billing_workspaces WHERE org_id=?",checkedUuid(org.text("id"))){it.getString("customer_id")}.firstOrNull()
        }?:throw Problem(404,"NO_BILLING_ACCOUNT","Start a subscription to open the billing portal.")
        return safeStripeUrl(stripe("/billing_portal/sessions",mapOf("customer" to customer,"return_url" to settings.origin+"/w/$slug/billing")).text("url"),"billing.stripe.com")
    }
    fun event(raw:ByteArray,signature:String?){
        demand(configuredCookies,503,"BILLING_NOT_CONFIGURED","Billing webhooks are unavailable.")
        demand(stripeSignature(raw,signature,webhookKey!!,Instant.now().epochSecond),400,"WEBHOOK_SIGNATURE","The webhook signature was invalid.")
        val event=codec.parseToJsonElement(raw.toString(Charsets.UTF_8)).jsonObject
        demand(event.flag("livemode")==live,400,"WEBHOOK_MODE","Webhook mode and environment must match.")
        val type=event.text("type")
        if(type !in setOf("checkout.session.completed","customer.subscription.created","customer.subscription.updated","customer.subscription.deleted"))return
        val eventId=event.text("id")
        demand(eventId.matches(Regex("^evt_[A-Za-z0-9]+$")),400,"WEBHOOK_EVENT","The event identifier was invalid.")
        val item=event.obj("data").obj("object")
        val id=if(type.startsWith("checkout.")) item.text("subscription") else item.text("id")
        if(!id.matches(Regex("^sub_[A-Za-z0-9]+$")))return
        val current=stripe("/subscriptions/$id")
        val metadata=current.obj("metadata");val orgRef=metadata.text("workspace");val sku=metadata.text("sku")
        if(orgRef.isBlank()||sku.isBlank())return
        val org=checkedUuid(orgRef)
        val product=current.obj("items").arr("data").singleOrNull()?.obj("price")?:return
        val priceId=product.text("id")
        val activeSku=prices.entries.firstOrNull{it.value.jsonPrimitive.content==priceId}?.key?:return
        demand(sku==activeSku,409,"PRICE_NOT_RECOGNIZED","The subscription price did not match the Mobimarkt plan.")
        val (plan,cadence,currency)=sku.split('.')
        val customer=current.text("customer")
        demand(customer.matches(Regex("^cus_[A-Za-z0-9]+$")),400,"CUSTOMER_ID","The billing customer identifier was invalid.")
        console.pg.transaction{db->
            val workspace=db.workspace(org.toString(),true)
            demand(!workspace.flag("demo"),403,"DEMO_BILLING","Demo workspaces cannot be billed.")
            val saved=db.execute("INSERT INTO billing_events(event_id) VALUES (?) ON CONFLICT DO NOTHING",eventId)
            if(saved==0)return@transaction
            val existing=db.query("SELECT customer_id,subscription_id,status FROM billing_workspaces WHERE org_id=?",org){
                Triple(it.getString("customer_id"),it.getString("subscription_id"),it.getString("status"))
            }.firstOrNull()
            demand(existing==null||existing.first==customer&&
                (existing.second==id||existing.third in setOf("canceled","incomplete_expired")),409,"BILLING_BINDING","The webhook did not match the workspace billing identity.")
            db.execute("""INSERT INTO billing_workspaces VALUES (?,?,?,?,?,?,?, ?,now()) ON CONFLICT(org_id) DO UPDATE SET
                customer_id=EXCLUDED.customer_id,subscription_id=EXCLUDED.subscription_id,price_id=EXCLUDED.price_id,
                plan=EXCLUDED.plan,currency=EXCLUDED.currency,cadence=EXCLUDED.cadence,status=EXCLUDED.status,updated_at=now()""",
                org,customer,id,priceId,plan,currency,cadence,current.text("status"))
            db.execute("DELETE FROM workspace_billing_checkout WHERE org_id=?",org)
            db.audit(workspace,"Stripe","billing.subscription_synced",plan)
        }
    }
    private fun stripe(path:String,values:Map<String,String>?=null,key:String?=null):JsonObject{
        val builder=HttpRequest.newBuilder(URI("https://api.stripe.com/v1"+path)).timeout(Duration.ofSeconds(20))
            .header("Authorization","Bearer $secret")
        key?.let{builder.header("Idempotency-Key",it)}
        if(values!=null)builder.header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form(values))) else builder.GET()
        val (status,body)=boundedResponse(builder.build(),256*1024)
        demand(status in 200..299,502,"BILLING_PROVIDER","The payment provider could not complete the request.")
        return codec.parseToJsonElement(body).jsonObject
    }
}
private fun safeStripeUrl(url:String,host:String):String{
    val uri=URI(url)
    demand(uri.scheme=="https"&&uri.host==host&&uri.userInfo==null,502,"UNSAFE_REDIRECT","The payment provider did not return a verified redirect.")
    return uri.toString()
}
internal fun stripeSignature(body:ByteArray,header:String?,secret:String,now:Long):Boolean{
    if(header.isNullOrBlank()||header.length>4096)return false
    val parts=header.split(',').mapNotNull{part->part.trim().split('=',limit=2).takeIf{it.size==2}}
    val timestamp=parts.singleOrNull{it[0]=="t"}?.get(1)?.toLongOrNull()?:return false
    if(timestamp !in now-300..now+300)return false
    val mac=Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(secret.toByteArray(),"HmacSHA256"));update("$timestamp.".toByteArray())}
    val expected=mac.doFinal(body).hex().toByteArray()
    return parts.any{it[0]=="v1"&&MessageDigest.isEqual(it[1].toByteArray(),expected)}
}
