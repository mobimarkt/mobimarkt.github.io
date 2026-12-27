package com.mobimarkt.backend

import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.*

internal class ConsoleWorker(private val pg:Pg, private val demoEnabled:Boolean) {
    fun cycle() {
        val jobs=pg.transaction{db->
            db.query("""WITH ready AS (
                 SELECT id FROM deployment_jobs job
                 WHERE ((state='QUEUED' AND next_run<=now()) OR (state='RUNNING' AND lease_until<now()))
                 AND (? OR EXISTS(SELECT 1 FROM workspaces w WHERE w.id=job.org_id AND w.data->>'demo' IS DISTINCT FROM 'true'))
                 ORDER BY next_run LIMIT 8 FOR UPDATE SKIP LOCKED
              ) UPDATE deployment_jobs job SET state='RUNNING',attempts=attempts+1,fence=fence+1,lease_until=now()+interval '2 minutes'
              FROM ready WHERE job.id=ready.id RETURNING job.id,job.org_id,job.release_id,job.target_id,job.fence,job.attempts""", demoEnabled){
                Claimed(checkedUuid(it.getString("id")),checkedUuid(it.getString("org_id")),checkedUuid(it.getString("release_id")),
                    checkedUuid(it.getString("target_id")),it.getInt("fence"),it.getInt("attempts"))
            }
        }
        for(job in jobs)runCatching{complete(job)}.onFailure{
            System.err.println("Mobimarkt worker request failed: "+it.javaClass.simpleName)
        }
    }
    private data class Claimed(val id:UUID,val org:UUID,val release:UUID,val target:UUID,val fence:Int,val attempts:Int)

    private fun complete(job:Claimed)=pg.transaction{db->
        val workspace=db.workspace(job.org.toString(),true)
        val release=workspace.find("releases",job.release)
        val target=release.find("targets",job.target)
        val plan=release.obj("plan")
        val role=workspace.arr("members").find{it.text("subject")==release.text("submittedBy")}?.text("role")
        val grant=release.value("submittedViaMobile")
        val deviceOk=grant==null||db.query("SELECT 1 FROM mobile_grants WHERE id=? AND org_id=? AND subject=? AND revoked_at IS NULL AND expires>now()",
            checkedUuid(grant),job.org,release.text("submittedBy")){true}.isNotEmpty()
        val current=plan.value("expiresAt")?.let{Instant.parse(it).isAfter(Instant.now())}==true&&
            plan.value("hash")!=null&&plan.text("hash")==plan.obj("approval").text("hash")&&plan.text("snapshotHash")==snapshotHash(workspace,release)
        val result=when{
            target.text("state")=="CANCELED"->"CANCELED" to "Canceled before submission."
            !current||role !in setOf("OWNER","RELEASE_MANAGER")||!deviceOk->"BLOCKED" to "Approval or submitter access changed before execution."
            !workspace.flag("demo")->"MANUAL_ACTION_REQUIRED" to "Provider certification is required. Confirm the release in the official console."
            target.text("store")=="SAMSUNG_GALAXY"&&job.attempts==1->"RETRY_WAIT" to "Simulated transient upload failure. This fixture can be retried."
            target.text("store")=="OPPO_APP_MARKET"->"MANUAL_ACTION_REQUIRED" to "Simulated partner eligibility action."
            else->"SUBMITTED" to "Simulated submission received. No store request was made."
        }
        val sealed=db.execute("UPDATE deployment_jobs SET state='DONE',lease_until=NULL WHERE id=? AND fence=? AND state='RUNNING'",job.id,job.fence)
        if(sealed==0)return@transaction
        val updated=target.with("state" to JsonPrimitive(result.first),"note" to JsonPrimitive(result.second),
            "attempts" to JsonPrimitive(job.attempts),"updatedAt" to JsonPrimitive(now()))
        db.saveWorkspace(workspace.replaceItem("releases",release.replaceItem("targets",updated)))
        db.audit(workspace,"Release worker","target."+result.first.lowercase(),job.target.toString())
    }

    fun action(console:ConsoleData,cookie:String?,slug:String,releaseId:UUID,targetId:UUID,mode:String):JsonObject =
        console.access(cookie,slug,"submit",true){db,org,actor->
            val release=org.find("releases",releaseId)
            val target=release.find("targets",targetId)
            val state=target.text("state")
            val changed=when(mode){
                "retry"->{
                    val plan=release.obj("plan")
                    demand(org.flag("demo")&&state=="RETRY_WAIT"&&plan.text("snapshotHash")==snapshotHash(org,release)&&
                        Instant.parse(plan.text("expiresAt")).isAfter(Instant.now()),409,"RETRY_UNAVAILABLE","The target does not have a retryable approved attempt.")
                    val updated=db.execute("UPDATE deployment_jobs SET state='QUEUED',next_run=now(),lease_until=NULL WHERE org_id=? AND release_id=? AND target_id=? AND state='DONE'",
                        checkedUuid(org.text("id")),releaseId,targetId)
                    demand(updated==1,409,"JOB_CHANGED","The queue changed. Reload the release.")
                    target.with("state" to JsonPrimitive("QUEUED"),"note" to JsonPrimitive("Retry queued."))
                }
                "cancel"->{
                    demand(state=="QUEUED",409,"CANCEL_UNAVAILABLE","Only a queued target can be canceled.")
                    val updated=db.execute("UPDATE deployment_jobs SET state='DONE' WHERE org_id=? AND release_id=? AND target_id=? AND state='QUEUED'",
                        checkedUuid(org.text("id")),releaseId,targetId)
                    demand(updated==1,409,"JOB_CHANGED","The target has already been claimed.")
                    target.with("state" to JsonPrimitive("CANCELED"),"note" to JsonPrimitive("Canceled before execution."))
                }
                "attest"->{
                    demand(state in listOf("BLOCKED","MANUAL_ACTION_REQUIRED"),409,"NO_MANUAL_ACTION","The target has no open manual action.")
                    target.with("acknowledged" to JsonPrimitive(true),"note" to JsonPrimitive("Manual action recorded. Provider outcome remains unverified."))
                }
                else->throw Problem(404,"NOT_FOUND","Unknown target action.")
            }.with("updatedAt" to JsonPrimitive(now()))
            db.saveWorkspace(org.replaceItem("releases",release.replaceItem("targets",changed)))
            db.audit(org,actor.name,"target."+mode,targetId.toString())
            changed
        }
}
