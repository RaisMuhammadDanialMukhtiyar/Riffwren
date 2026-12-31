package dev.zoop.player

import android.Manifest.permission.*
import android.app.*
import android.appwidget.*
import android.content.*
import android.content.pm.*
import android.graphics.drawable.Icon
import android.net.Uri
import android.widget.RemoteViews
import android.text.format.Formatter
import java.io.File
import java.security.MessageDigest

const val RESUME_ACTION="dev.zoop.player.RESUME"
const val AUDIO_ACTION="dev.zoop.player.AUDIO"

fun Context.installShortcuts(){
    runCatching{
        val manager=getSystemService(ShortcutManager::class.java)
        if(manager.dynamicShortcuts.isNotEmpty())return
        fun shortcut(action:String,name:String)=ShortcutInfo.Builder(this,action)
            .setShortLabel(name).setIcon(Icon.createWithResource(this,R.mipmap.zoop))
            .setIntent(Intent(this,MainActivity::class.java).setAction(action)).build()
        manager.dynamicShortcuts=listOf(shortcut(RESUME_ACTION,"Resume video"),shortcut(AUDIO_ACTION,"Audio"))
    }
}
class ResumeWidget:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        val click=PendingIntent.getActivity(context,7,Intent(context,MainActivity::class.java).setAction(RESUME_ACTION),PendingIntent.FLAG_IMMUTABLE)
        val view=RemoteViews(context.packageName,R.layout.resume)
        view.setOnClickPendingIntent(R.id.resumeLast,click)
        manager.updateAppWidget(ids,view)
    }
}

class LocalLog(context:Context){
    private val file=File(context.filesDir,"diagnostics.txt")
    @Synchronized fun record(error:Throwable,details:String=""){
        // Never log paths, tags, user-entered text or exception messages.
        runCatching{
            val report=buildString{
                appendLine(java.time.Instant.now().toString()+" · API "+android.os.Build.VERSION.SDK_INT)
                if(details.isNotBlank())appendLine(details.take(512))
                generateSequence(error){it.cause}.take(5).forEach{cause->
                    appendLine(cause.javaClass.name)
                    cause.stackTrace.take(8).forEach{appendLine("  "+it.className+"."+it.methodName+" "+it.lineNumber)}
                }
            }
            file.writeText((report+read()).take(65536))
        }
    }
    @Synchronized fun read()=runCatching{file.readText()}.getOrDefault("")
    @Synchronized fun clear(){file.delete()}
}
class ZoopApp:Application(){
    override fun onCreate(){
        super.onCreate()
        IndexJob.configure(this)
        val previous=Thread.getDefaultUncaughtExceptionHandler()?:return
        val log=LocalLog(this)
        Thread.setDefaultUncaughtExceptionHandler{thread,error->
            try{if(error !is OutOfMemoryError)log.record(error)}finally{previous.uncaughtException(thread,error)}
        }
    }
}

class LibraryTools(val a:MainActivity){
    private fun granted(name:String)=a.checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED
    private fun available(role:Int)=if(role==1)granted(READ_MEDIA_AUDIO) else granted(READ_MEDIA_VIDEO)||granted(READ_MEDIA_VISUAL_USER_SELECTED)
    fun device(){
        a.sheet("Scan device media"){
            put(a.label("Folder access works independently. To include other local files, choose a media type below. Android lets you limit video access to selected files.",14,a.palette.muted).apply{pad(12)})
            for(i in 0..1){
                val enabled=a.flag("device$i")&&available(i)
                val title=if(i==0)"Videos" else "Music and audio"
                put(a.tile(title,if(!enabled)"Off" else if(i==0&&!granted(READ_MEDIA_VIDEO))"Selected videos" else "On",selected=enabled){
                    if(enabled){a.set("device$i",false);a.refresh(true);device()}else request(i)
                })
                if(i==0&&enabled&&!granted(READ_MEDIA_VIDEO))put(a.tile("Change selected videos"){request(0)})
            }
            put(a.tile("Manage Android permissions"){a.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+a.packageName)))})
        }
    }
    private fun request(role:Int){
        val permissions=if(role==1)arrayOf(READ_MEDIA_AUDIO) else arrayOf(READ_MEDIA_VIDEO,READ_MEDIA_VISUAL_USER_SELECTED)
        a.requestPermissions(permissions,40+role)
    }
    fun permissionResult(role:Int){
        val allowed=available(role)
        a.set("device$role",allowed)
        if(!allowed)a.popup("You can still add a folder or open one file")
        a.refresh(allowed)
    }
    fun history(audio:Boolean){
        val all=a.prefs.all
        val current=a.allEntries().associateBy{it.uri}
        val missing=all.keys.filter{it.startsWith("seen:")}.map{it.removePrefix("seen:")}.filter{
            it !in current && all["lastAudio:"+it]==audio
        }
        a.sheet("History"){
            put(a.label("Unavailable files · ${missing.size}",16,a.palette.muted).apply{pad(12)})
            missing.take(50).forEach{uri->
                val e=Entry(uri,all["lastTitle:"+uri] as? String? ?: "Unavailable file","","",audio)
                if(a.collections.visible(e))put(a.tile(e.name,"Unavailable · tap to forget"){
                    a.prefs.edit().remove("seen:"+uri).remove("lastTitle:"+uri).remove("lastAudio:"+uri).apply();history(audio)
                })
            }
            put(a.tile("Clear all history","Remove audio and video history and resume positions"){
                a.sheet("Clear all history?"){
                    put(a.tile("Clear history and progress","Your files, favourites and bookmarks will stay in place."){
                        val ed=a.prefs.edit()
                        all.keys.filter{key->listOf("seen:","lastTitle:","lastAudio:","resume:").any{key.startsWith(it)}}.forEach{ed.remove(it)}
                        ed.apply();a.showLibrary()
                    })
                }
            })
        }
    }
    fun accessibility(){
        val languages=listOf("English","اردو","العربية")
        a.sheet("Language & accessibility"){
            put(a.tile("Language",languages[a.prefs.getInt("language",0)]){
                a.options("Language",languages,a.prefs.getInt("language",0)){a.set("language",it);a.showLibrary();a.session?.restyle()}
            })
            put(a.onOff("Reduce motion","reduceMotion"){accessibility()})
            put(a.tile("System captions"){runCatching{a.startActivity(Intent(android.provider.Settings.ACTION_CAPTIONING_SETTINGS))}.onFailure{a.popup("Caption settings unavailable")}})
            put(a.label("Keyboard shortcuts\nSpace  ·  Play or pause\nJ / L  ·  Seek 10 seconds\nC  ·  Subtitles\nQ  ·  Queue",14,a.palette.muted).apply{pad(14)})
        }
    }
    fun diagnostics(){
        a.sheet("Local diagnostics"){
            put(a.label("Riffwren keeps crash types, phone model and playback decoder details here. Reports exclude file names and paths. Nothing is sent automatically.",14,a.palette.muted).apply{pad(12)})
            put(a.tile("Export log"){a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="text/plain";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,"Riffwren-errors.txt")},95)})
            put(a.tile("Clear log"){a.logs.clear();diagnostics()})
            put(a.label(a.logs.read().take(2200).ifEmpty{"No errors recorded"},12).apply{pad(12)})
        }
    }
    fun result(code:Int,result:Int,data:Intent?):Boolean{
        if(code!=95)return false
        if(result==Activity.RESULT_OK)data?.data?.let{uri->
            Thread{
                val ok=runCatching{requireNotNull(a.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write(a.logs.read())}}.isSuccess
                a.runOnUiThread{a.popup(if(ok)"Log exported" else "Could not save log")}
            }.start()
        }
        return true
    }
    private var finding=false
    fun storage(){
        val files=a.allEntries().filter(a.collections::visible)
        a.sheet("Storage & duplicates"){
            for(music in listOf(false,true)){
                val rows=files.filter{it.audio==music}
                val used=Formatter.formatFileSize(a,rows.sumOf{it.bytes.coerceAtLeast(0L)})
                put(a.label("${rows.size} "+(if(music)"tracks" else "videos")+"  ·  $used",18).apply{pad(12)})
            }
            put(a.tile("Find exact duplicates","Read equal-size files and compare their contents. This may take several minutes."){
                if(!finding)find(files)else a.popup("Already checking files")
            })
            files.groupBy{it.folder}.entries.sortedByDescending{it.value.sumOf{e->e.bytes}}.take(50).forEach{(name,rows)->
                put(a.label(name+"  ·  "+Formatter.formatFileSize(a,rows.sumOf{it.bytes}),14,a.palette.muted).apply{pad(12,6)})
            }
        }
    }
    private fun find(files:List<Entry>){
        finding=true
        a.popup("Checking equal-size files…")
        Thread{
            val groups=mutableListOf<List<Entry>>()
            val buffer=ByteArray(128*1024)
            var failed=0
            for(rows in files.filter{it.bytes>0}.groupBy{it.bytes}.values){
                if(rows.size<2)continue
                val byContent=linkedMapOf<String,MutableList<Entry>>()
                for(e in rows){
                    if(a.isDestroyed)return@Thread
                    val hash=runCatching{
                        val md=MessageDigest.getInstance("SHA-256")
                        var bytes=0L
                        requireNotNull(a.contentResolver.openInputStream(Uri.parse(e.uri))).use{input->
                            while(true){
                                if(a.isDestroyed)return@Thread
                                val n=input.read(buffer)
                                if(n<0)break
                                md.update(buffer,0,n);bytes+=n
                            }
                        }
                        require(bytes==e.bytes)
                        android.util.Base64.encodeToString(md.digest(),android.util.Base64.NO_WRAP)
                    }.getOrNull()
                    if(hash!=null)byContent.getOrPut(hash){mutableListOf()}.add(e)else failed++
                }
                groups.addAll(byContent.values.filter{it.size>1})
            }
            a.runOnUiThread{
                finding=false
                if(a.isDestroyed||a.isFinishing)return@runOnUiThread
                val matches=groups.map{it.filter(a.collections::visible)}.filter{it.size>1}
                a.sheet("Duplicate groups · ${matches.size}"){
                    put(a.label("No files changed. $failed unreadable. Check each location before deleting copies.",14,a.palette.muted).apply{pad(12)})
                    matches.take(50).forEachIndexed{i,items->
                        items.take(20).forEach{e->put(a.tile(e.name,"Group ${i+1} · ${e.folder} · ${e.size}"){a.itemMenu(e)})}
                    }
                }
            }
        }.start()
    }
}
