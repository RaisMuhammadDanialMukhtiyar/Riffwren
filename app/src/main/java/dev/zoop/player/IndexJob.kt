package dev.zoop.player

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.net.Uri

/** Coalesce MediaStore changes and populate the same metadata cache used on launch.
 * The foreground library rechecks read access before showing a saved listing. */
class IndexJob:JobService(){
    companion object {
        private const val ID=411
        fun configure(context:Context,replace:Boolean=false){
            val enabled=context.getSharedPreferences("zoop",Context.MODE_PRIVATE).getBoolean("backgroundIndex",false)
            val scheduler=context.getSystemService(JobScheduler::class.java)?:return
            if(!enabled){
                if(scheduler.getPendingJob(ID)!=null)scheduler.cancel(ID)
                return
            }
            if(!replace&&scheduler.getPendingJob(ID)!=null)return
            val trigger=JobInfo.TriggerContentUri(Uri.parse("content://media"),JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS)
            val job=JobInfo.Builder(ID,ComponentName(context,IndexJob::class.java))
                .addTriggerContentUri(trigger)
                .setTriggerContentUpdateDelay(30_000)
                .setTriggerContentMaxDelay(180_000)
                .setRequiresBatteryNotLow(true)
                .build()
            scheduler.schedule(job)
        }
    }
    private var active:FolderRepository?=null
    override fun onStartJob(params:JobParameters):Boolean{
        val prefs=getSharedPreferences("zoop",MODE_PRIVATE)
        if(!prefs.getBoolean("backgroundIndex",false))return false
        val repo=FolderRepository(this,prefs)
        active=repo
        repo.scan({},finished={
            mainExecutor.execute{
                if(active===repo){
                    active=null
                    repo.close()
                    jobFinished(params,false)
                    configure(this,true)
                }
            }
        }){}
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean{
        active?.close();active=null
        return getSharedPreferences("zoop",MODE_PRIVATE).getBoolean("backgroundIndex",false)
    }
}
