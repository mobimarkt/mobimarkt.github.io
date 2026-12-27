package com.mobimarkt.backend

import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.serialization.json.*

internal class ConsoleWorker(private val pg:Pg, private val demoEnabled:Boolean,
                             private val publishing: Publishing = Publishing(),
                             private val publisher: StorePublisher = StorePublisher()) {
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
        if (jobs.isEmpty()) return
        // At most eight claims per cycle. A slow binary upload must not delay the other stores.
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            for (job in jobs) executor.submit {
                runCatching { complete(job) }.onFailure {
                    System.err.println("Mobimarkt worker request failed: " + it.javaClass.simpleName)
                }
            }
        }
    }
    private data class Claimed(val id:UUID,val org:UUID,val release:UUID,val target:UUID,val fence:Int,val attempts:Int)

    private fun eligible(workspace: JsonObject, release: JsonObject): Boolean {
        val plan = release.obj("plan")
        fun manager(subject: String) = workspace.arr("members").any {
            it.text("subject") == subject && it.text("role") in setOf("OWNER","RELEASE_MANAGER")
        }
        val clientOk = release.value("submittedViaClient")?.let { id ->
            workspace.arr("apiClients").any {
                it.text("id") == id && it.text("by") == release.text("submittedBy") &&
                    it.text("projectId") == release.text("projectId") && Instant.parse(it.text("expiresAt")).isAfter(Instant.now()) &&
                    JsonPrimitive("submit") in it.getValue("scopes").jsonArray
            }
        } ?: true
        return clientOk && release.value("submittedViaMobile") == null &&
            manager(release.text("submittedBy")) && workspace.arr("members").any { it.text("role") in setOf("OWNER","RELEASE_MANAGER") &&
                digest(it.text("subject")) == plan.obj("approval").text("approverHash") } &&
            plan.value("expiresAt")?.let { Instant.parse(it).isAfter(Instant.now()) } == true &&
            plan.value("hash") != null && plan.text("hash") == plan.obj("approval").text("hash") &&
            plan.text("snapshotHash") == snapshotHash(workspace,release)
    }

    private fun submission(workspace: JsonObject, release: JsonObject, target: JsonObject): Submission? {
        if (!eligible(workspace,release)) return null
        val plan = release.obj("plan")
        val current = planTarget(workspace, workspace.find("projects",checkedUuid(release.text("projectId"))),
            release,target,plan.text("snapshotHash"),publishing)
        val approved = plan.arr("targets").singleOrNull { it.text("store") == target.text("store") }
        if (current != approved || current.text("mode") != "API") return null
        val permit = publishing.permit(workspace,target,plan.text("snapshotHash")) ?: return null
        if (permit.description() != current.obj("authorization")) return null
        return Submission(workspace.text("id"),release,current,workspace.find("files",checkedUuid(target.text("buildId"))),permit)
    }

    private fun complete(job: Claimed) {
        val input = pg.transaction { db ->
            val org = db.workspace(job.org.toString(),true)
            val release = org.find("releases",job.release)
            val target = release.find("targets",job.target)
            if (org.flag("demo") || target.text("state") != "QUEUED") return@transaction null
            val request = submission(org,release,target) ?: return@transaction null
            val claimed = db.execute("""UPDATE deployment_jobs SET lease_until=now()+interval '8 minutes'
                WHERE id=? AND fence=? AND state='RUNNING'""",job.id,job.fence)
            if (claimed == 0) return@transaction null
            val intent = request.intent
            val reserved = db.execute("""INSERT INTO store_dispatches(job_id,store,app_id,destination,sha256,phase)
                VALUES (?,?,?,?,?,'RESERVED') ON CONFLICT DO NOTHING""",
                job.id,intent.text("store"),intent.text("appId"),intent.text("destination"),intent.text("sha256"))
            if (reserved != 1) return@transaction null
            val running = target.with("state" to JsonPrimitive("DISPATCHING"),"updatedAt" to JsonPrimitive(now()))
            db.saveWorkspace(org.replaceItem("releases",release.replaceItem("targets",running)))
            db.audit(org,"Release worker","target.dispatching",job.target.toString())
            request
        }
        // Provider I/O happens outside DB transactions. A reclaimed dispatch must be reconciled manually.
        val receipt = if (input == null) null else try {
            publisher.submit(input) { phase, reference ->
                pg.transaction { db ->
                    val org = db.workspace(job.org.toString(),true)
                    val release = org.find("releases",job.release)
                    val target = release.find("targets",job.target)
                    check(target.text("state") == "DISPATCHING" && submission(org,release,target) != null)
                    check(db.execute("""UPDATE deployment_jobs SET lease_until=now()+interval '8 minutes'
                        WHERE id=? AND fence=? AND state='RUNNING'""",job.id,job.fence) == 1)
                    check(db.execute("""UPDATE store_dispatches SET phase=?,provider_reference=?,updated_at=now()
                        WHERE job_id=?""",phase,reference,job.id) == 1)
                    db.audit(org,"Release worker","store."+phase.lowercase(),job.target.toString())
                }
            }
        } catch (_: Exception) {
            null // Never copy tokens, request bodies or upstream errors into the workspace.
        }
        finish(job,receipt)
    }

    private fun finish(job:Claimed, receipt: ProviderReceipt?)=pg.transaction{db->
        val workspace=db.workspace(job.org.toString(),true)
        val release=workspace.find("releases",job.release)
        val target=release.find("targets",job.target)
        val dispatch = db.query("SELECT phase,provider_reference FROM store_dispatches WHERE job_id=?",job.id) {
            it.getString("phase") to it.getString("provider_reference")
        }.singleOrNull()
        val result=when{
            target.text("state")=="CANCELED"->"CANCELED" to "Canceled before submission."
            receipt != null -> receipt.state to receipt.message
            dispatch != null -> "MANUAL_ACTION_REQUIRED" to "Check the store before retrying. Last checkpoint: " + dispatch.first
            !eligible(workspace,release)->"BLOCKED" to "Approval or submitter access changed before execution."
            !workspace.flag("demo")->"MANUAL_ACTION_REQUIRED" to "Check account authorization, app identity and previous dispatches. No new request sent."
            target.text("store")=="SAMSUNG_GALAXY"&&job.attempts==1->"RETRY_WAIT" to "Simulated transient upload failure. This fixture can be retried."
            target.text("store")=="OPPO_APP_MARKET"->"MANUAL_ACTION_REQUIRED" to "Simulated partner eligibility action."
            else->"SUBMITTED" to "Simulated submission received. No store request was made."
        }
        val sealed=db.execute("UPDATE deployment_jobs SET state='DONE',lease_until=NULL WHERE id=? AND fence=? AND state='RUNNING'",job.id,job.fence)
        if(sealed==0)return@transaction
        if (receipt != null) db.execute("""UPDATE store_dispatches SET phase=?,provider_reference=?,updated_at=now()
            WHERE job_id=?""",receipt.state,receipt.reference,job.id)
        val updated=target.with("providerReference" to (receipt?.reference ?: dispatch?.second)?.let(::JsonPrimitive),"state" to JsonPrimitive(result.first),"note" to JsonPrimitive(result.second),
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
                    demand(state == "MANUAL_ACTION_REQUIRED" && !target.flag("acknowledged"),409,"NO_MANUAL_ACTION","The target has no open manual action.")
                    target.with("acknowledged" to JsonPrimitive(true),"checkedAt" to JsonPrimitive(now()))
                }
                else->throw Problem(404,"NOT_FOUND","Unknown target action.")
            }.with("updatedAt" to JsonPrimitive(now()))
            db.saveWorkspace(org.replaceItem("releases",release.replaceItem("targets",changed)))
            db.audit(org,actor.name,"target."+mode,targetId.toString())
            changed
        }
}
