package dev.zoop.player

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns.*
import android.widget.EditText
import android.widget.ProgressBar
import java.util.concurrent.Executors

internal enum class ShotFormat(val ext:String,val mime:String,val codec:android.graphics.Bitmap.CompressFormat){
    PNG("png","image/png",android.graphics.Bitmap.CompressFormat.PNG),
    JPEG("jpg","image/jpeg",android.graphics.Bitmap.CompressFormat.JPEG),
    WEBP("webp","image/webp",android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS)
}

class Exports(val a:MainActivity){
    internal val shotFormat get()=ShotFormat.entries[a.prefs.getInt("shotFormat",0).coerceIn(0,2)]
    internal fun shotName(e:Entry,at:Long):String{
        val title=e.name.substringBeforeLast('.').take(48)
        val date=java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS",java.util.Locale.ROOT).format(java.util.Date())
        return when(a.prefs.getInt("shotName",0)){
            1->"$title-$date"
            2->"Riffwren-$date"
            else->"$title-frame-$at"
        }
    }
    private val resolver=a.contentResolver
    private val worker=Executors.newSingleThreadExecutor()
    private var pending=emptyList<Entry>()
    private var transfer=emptyList<Entry>()
    private var cut=false
    private var deviceCopies=emptyList<MediaTransfer.Receipt>()
    private var renameTo=""
    private fun Entry.uriObj()=Uri.parse(uri)
    private fun Entry.isMedia()=uriObj().authority==MediaStore.AUTHORITY
    fun close(){worker.shutdownNow()}

    fun details(e:Entry){
        task("Reading file",{inspect(a,e)}){info->
            a.sheet("File details"){
                info.details.forEach{(key,value)->
                    if(value.isNotBlank()){
                        put(a.label(key,13,a.accent,true).apply{pad(13,3)})
                        put(a.label(value,15).apply{pad(13,5);setTextIsSelectable(true)})
                    }
                }
            }
        }
    }
    fun still(e:Entry,position:Long){
        val at=position.coerceAtLeast(0)
        val format=shotFormat
        output(e,"frame-$at",format.ext,format.mime,"Pictures",shotName(e,at)){saveFrame(a,e,at,it,format.codec)}
    }
    fun show(e:Entry,position:Long=0L){
        val at=position.coerceAtLeast(0)
        a.sheet(e.name){
            put(a.tile("File details","Path, codecs, bit rate and frame rate",R.drawable.ic_info){details(e)})
            if(!e.audio){
                put(a.tile("Trim or cut","Keep or remove a section in a copy",R.drawable.ic_film){
                    task("Reading video",{inspect(a,e)}){edit(e,it,at)}
                })
                put(a.tile("Save frame at "+LibraryRules.clock(at),"${shotFormat.name} without player controls",R.drawable.ic_image){
                    still(e,at)
                })
                put(a.tile("Extract audio","Choose a soundtrack and format",R.drawable.ic_fileaudio){
                    task("Reading audio",{inspect(a,e)}){audio(e,it)}
                })
            }
            put(a.tile("Rename",res=R.drawable.ic_pencil){rename(e)})
            actions(listOf(e))
        }
    }

    fun rename(e:Entry){
                val suffix=if(e.name.lastIndexOf('.')>0)"."+e.name.substringAfterLast('.') else ""
                val field=EditText(a).apply{
                    setSingleLine();setTextColor(a.palette.ink);setText(e.name.removeSuffix(suffix))
                    contentDescription="New file name";selectAll();pad(13,8);minHeight=a.dp(48)
                }
                a.sheet("Rename original"){
                    put(a.label(e.name,14,a.palette.muted).apply{pad(13,6)})
                    put(field)
                    if(suffix!="")put(a.label("Extension stays $suffix",13,a.palette.muted).apply{pad(13,4)})
                    put(a.pill("Rename",true){
                        val stem=field.text.toString().trim()
                        val name=stem+suffix
                        when{
                            stem.isBlank()||stem.startsWith('.')||stem.any{it<' ' || it in "\\/:*?\"<>|"}||name.toByteArray().size>255->
                                field.error="Use a shorter name without special characters or a leading dot"
                            name==e.name->field.error="Choose a different name"
                            else->{a.dialog?.dismiss();renameTo=name;change(listOf(e),61)}
                        }
                    })
                }
    }

    fun batch(entries:List<Entry>){
        val files=entries.distinctBy{it.uri}
        if(files.isNotEmpty())a.sheet(files.size.toString()+" selected"){actions(files)}
    }

    private fun android.widget.LinearLayout.actions(files:List<Entry>){
        put(a.tile("Copy to folder","Keep the originals",R.drawable.ic_folderplus){chooseDestination(files,false)})
        put(a.tile("Move to folder","Cut and paste after checking the copy",R.drawable.ic_folderopen){chooseDestination(files,true)})
        put(a.tile("Share","Use the Android share menu",R.drawable.ic_chevronright){share(files)})
        if(files.all{it.isMedia()})put(a.tile("Move to trash","Restore later from Android trash",R.drawable.ic_trash2){confirm(files,62)})
        put(a.tile("Delete permanently",res=R.drawable.ic_trash2){confirm(files,60)})
    }

    fun share(files:List<Entry>){
            try{
                val uris=ArrayList(files.map{it.uriObj()})
                val send=Intent(if(uris.size==1)Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply{
                    type=when{files.all{it.audio}->"audio/*";files.none{it.audio}->"video/*";else->"*/*"}
                    if(uris.size==1)putExtra(Intent.EXTRA_STREAM,uris.first()) else putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris)
                    clipData=ClipData.newRawUri("Media",uris.first()).apply{uris.drop(1).forEach{addItem(ClipData.Item(it))}}
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                a.startActivity(Intent.createChooser(send,"Share files"))
            }catch(_:Exception){a.popup("Cannot share these files. Check access or select fewer items.")}
    }

    fun deleteSelection(files:List<Entry>){
        if(files.isNotEmpty())confirm(files,if(files.all{it.isMedia()})62 else 60)
    }

    fun chooseDestination(files:List<Entry>,move:Boolean){
        if(files.isEmpty())return
        if(files.any{a.collections.privateEntry(it)})return a.popup("Unlock and remove files from Private before transferring.")
        transfer=files;cut=move
        try{
            a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply{
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            },64)
        }catch(_:ActivityNotFoundException){transfer=emptyList();a.popup("No folder picker available")}
    }
    private fun paste(files:List<Entry>,tree:Uri,move:Boolean){
        val folder=DocumentsContract.getTreeDocumentId(tree).substringAfterLast('/').substringAfterLast(':').ifBlank{"Selected folder"}
        a.sheet("Paste into $folder?"){
            put(a.label(files.joinToString("\n",limit=5){it.name},15).apply{pad(13,7)})
            put(a.label((if(move)"Originals are removed only after verification. " else "")+
                "Existing names are skipped. This folder will be added to your library.",14,a.palette.muted).apply{pad(13,7)})
            put(a.tile("Cancel"){})
            put(a.tile(if(move)"Paste and move" else "Paste copies"){
                task(if(move)"Moving and verifying" else "Copying and verifying",{
                    MediaTransfer.paste(a,tree,files,move)
                },false){done->
                    if(done.isNotEmpty())a.includeDestination(tree,done.map{it.source.audio}.distinct())
                    val moved=done.filter{it.moved}
                    recordMoves(moved)
                    a.refresh()
                    val retained=if(move)done.count{!it.moved&&!it.source.isMedia()} else 0
                    val summary=if(move)"Moved ${moved.size}"+(if(retained>0)" · $retained copied only" else "") else "Copied ${done.size}"
                    val skipped=files.size-done.size
                    a.popup(summary+if(skipped==0)"" else " · $skipped skipped. Check names, free space and folder write access.")
                    if(move){
                        deviceCopies=done.filter{it.source.isMedia()}
                        if(deviceCopies.isNotEmpty()){
                            try{
                                val request=MediaStore.createDeleteRequest(resolver,deviceCopies.map{it.source.uriObj()})
                                a.startIntentSenderForResult(request.intentSender,65,null,0,0,0)
                            }catch(_:Exception){deviceCopies=emptyList();a.popup("Copies verified. Android kept the device originals.")}
                        }
                    }
                }
            })
        }
    }
    private fun recordMoves(done:List<MediaTransfer.Receipt>){
        if(done.any{it.source.uri==a.session?.now?.uri})a.exitPlayer()
        done.forEach{a.onFileChanged(it.source,it.destination.toString())}
    }
    private fun confirm(files:List<Entry>,code:Int){
        val action=when(code){62->"Move to trash";63->"Restore";else->"Delete permanently"}
        a.sheet("$action?"){
            put(a.label(files.joinToString("\n",limit=8){it.name},15).apply{pad(13,6)})
            if(code==60)put(a.label("This deletes the originals from storage for all apps. It cannot be undone.",14,a.palette.muted).apply{pad(13,6)})
            put(a.tile("Cancel"){})
            put(a.tile("$action ("+files.size+")"){change(files,code)})
        }
    }

    fun trash(){
        task("Reading trash",{
            val files=mutableListOf<Entry>()
            val args=Bundle().apply{
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED,MediaStore.MATCH_ONLY)
                putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS,arrayOf(DATE_MODIFIED))
                putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION,ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            }
            for(volume in MediaStore.getExternalVolumeNames(a))for(audio in listOf(false,true)){
                val root=if(audio)MediaStore.Audio.Media.getContentUri(volume) else MediaStore.Video.Media.getContentUri(volume)
                runCatching{
                    resolver.query(root,arrayOf("_id",DISPLAY_NAME,RELATIVE_PATH,IS_TRASHED),args,null)?.use{c->
                        while(c.moveToNext()){
                            if(c.getInt(3)!=1)continue
                            val path=c.getString(2).orEmpty().trimEnd('/')
                            files.add(Entry(ContentUris.withAppendedId(root,c.getLong(0)).toString(),
                                c.getString(1)?:"Media",path.substringAfterLast('/'),"device:"+volume+"\n"+path,audio))
                        }
                    }
                }
            }
            files
        }){found->
            val files=found.filter{a.collections.visible(it)}
            fun page(offset:Int){
                a.sheet("Android trash"){
                    put(a.label("Android automatically removes expired items. Only accessible media is shown.",14,a.palette.muted).apply{pad(13,6)})
                    if(files.isEmpty())put(a.label("No visible items").apply{pad(13)})
                    if(offset>0)put(a.tile("Previous page"){page(offset-40)})
                    files.drop(offset).take(40).forEach{item->
                        put(a.tile(item.name,"Restore or delete"){
                            a.sheet(item.name){
                                put(a.tile("Restore"){confirm(listOf(item),63)})
                                put(a.tile("Delete permanently"){confirm(listOf(item),60)})
                            }
                        })
                    }
                    if(offset+40<files.size)put(a.tile("Next page"){page(offset+40)})
                }
            }
            page(0)
        }
    }

    private fun change(files:List<Entry>,code:Int){
        val media=files.filter{it.isMedia()}.map{it.uriObj()}
        if(media.isEmpty())return finishChanges(files,code)
        try{
            val request=when(code){
                60->MediaStore.createDeleteRequest(resolver,media)
                61->MediaStore.createWriteRequest(resolver,media)
                else->MediaStore.createTrashRequest(resolver,media,code==62)
            }
            pending=files
            a.startIntentSenderForResult(request.intentSender,code,null,0,0,0)
        }catch(_:Exception){pending=emptyList();a.popup("Cannot request file access. Try fewer items or a writable folder.")}
    }

    fun result(code:Int,result:Int,data:Intent?):Boolean{
        if(code==64){
            val files=transfer;transfer=emptyList()
            val tree=data?.data
            if(result==Activity.RESULT_OK&&tree!=null&&tree.scheme=="content"&&DocumentsContract.isTreeUri(tree)&&files.isNotEmpty())paste(files,tree,cut)
            return true
        }
        if(code==65){
            val copies=deviceCopies;deviceCopies=emptyList()
            if(result==Activity.RESULT_OK){
                recordMoves(copies);a.refresh()
                if(copies.isNotEmpty())a.popup("Moved ${copies.size} device files")
            }else a.popup("Copies kept. Originals were not removed.")
            return true
        }
        if(code !in 60..63)return false
        val files=pending
        pending=emptyList()
        if(result==Activity.RESULT_OK){
            if(files.isEmpty())a.refresh() else finishChanges(files,code)
        }
        return true
    }

    private fun finishChanges(files:List<Entry>,code:Int){
        val name=renameTo
        task("Updating files",{
            files.mapNotNull{e->
                runCatching{
                    val uri=e.uriObj()
                    // Approved MediaStore deletes and trash requests are executed by Android.
                    val updated=when{
                        code==61 && e.isMedia()->{
                            check(resolver.update(uri,ContentValues().apply{put(DISPLAY_NAME,name)},null,null)==1)
                            e.uri
                        }
                        e.isMedia()->null
                        !DocumentsContract.isDocumentUri(a,uri)->error("Not a document")
                        code==61->checkNotNull(DocumentsContract.renameDocument(resolver,uri,name)).toString()
                        else->{check(DocumentsContract.deleteDocument(resolver,uri));null}
                    }
                    e to updated
                }.getOrNull()
            }
        },false){done->
            if(code!=63 && done.any{it.first.uri==a.session?.now?.uri})a.exitPlayer()
            if(code==60||code==61)done.forEach{(e,uri)->a.onFileChanged(e,uri)} else a.refresh()
            a.popup(if(done.size!=files.size)"Updated "+done.size+" of "+files.size+". Check folder write access."
                else when(code){60->"Deleted";61->"Renamed";62->"Moved to trash";else->"Restored"})
        }
    }

    private fun audio(e:Entry,info:MediaDetails){
        val tracks=info.tracks.filter{it.mime.startsWith("audio/")}
        if(tracks.isEmpty())return a.popup("No readable audio track.")
        a.sheet("Extract audio"){
            for(t in tracks){
                put(a.label(t.description,14,a.palette.muted).apply{pad(13,6)})
                if(t.mime=="audio/mp4a-latm")put(a.tile("Original AAC","M4A · No re-encoding"){
                    output(e,"track-"+t.index,"m4a","audio/mp4","Music"){saveTracks(a,e,it,listOf(t),null)}
                })
                if(t.mime=="audio/mpeg")put(a.tile("Original MP3","MP3 · No re-encoding"){
                    output(e,"track-"+t.index,"mp3","audio/mpeg","Music"){copyMp3(a,e,t,it)}
                })
                if(info.mp3 && t.mime!="audio/mpeg")put(a.tile("Convert to MP3"){
                    output(e,"track-"+t.index,"mp3","audio/mpeg","Music"){convertAudio(a,e,t,it,true)}
                })
                if(t.mime!="audio/mp4a-latm")put(a.tile("Convert to AAC","M4A · Uses the device encoder"){
                    output(e,"track-"+t.index,"m4a","audio/mp4","Music"){convertAudio(a,e,t,it,false)}
                })
                if(!info.mp3&&t.mime!="audio/mpeg")put(a.label("This device has no MP3 encoder.",13,a.palette.muted).apply{pad(13,5)})
            }
        }
    }

    private fun edit(e:Entry,info:MediaDetails,at:Long){
        val video=info.tracks.firstOrNull{it.mime.startsWith("video/")}
        val duration=info.duration
        if(video==null||duration<=0)return a.popup("This video cannot be trimmed on this device.")
        val tracks=listOfNotNull(video,info.tracks.firstOrNull{it.mime.startsWith("audio/")})
        val web=video.mime in listOf("video/x-vnd.on2.vp8","video/x-vnd.on2.vp9")
        val ext=if(web)"webm" else "mp4"
        a.sheet("Trim or cut"){
            fun marker(title:String,initial:Long):()->Long{
                var ms=initial
                fun text()=title+"   "+LibraryRules.clock(ms)+"."+(ms%1000).toString().padStart(3,'0')
                val value=a.label(text(),15,strong=true).apply{pad(13,2)}
                put(value)
                put(a.slider((initial*10000/duration).toInt(),10000){p->
                    ms=duration*p/10000;value.text=text()
                }.apply{contentDescription=title})
                return {ms}
            }
            val start=marker("Start",at.takeIf{it in 0 until duration-1000}?:0)
            val end=marker("End",duration)
            put(a.label("Cuts use nearby keyframes. Includes only the first video and audio tracks.",14,a.palette.muted).apply{pad(13,6)})
            fun choose(remove:Boolean){
                val range=Selection(start(),end(),duration,remove)
                if(range.start>=range.end || (remove&&range.start==0L&&range.end==duration)){
                    a.popup("Select a range that leaves some video.")
                    return
                }
                output(e,if(remove)"cut" else "trim",ext,"video/$ext","Movies"){saveTracks(a,e,it,tracks,range,web)}
            }
            put(a.tile("Keep selection","Save only the section between the markers"){choose(false)})
            put(a.tile("Remove selection","Join the portions before and after the markers"){choose(true)})
        }
    }

    private fun output(e:Entry,suffix:String,extension:String,mime:String,folder:String,stem:String?=null,write:(java.io.FileDescriptor)->Unit){
        a.sheet("Save a copy?"){
            put(a.label("The new "+extension.uppercase()+" file will be visible to other apps in $folder/Riffwren. The original stays unchanged.",15).apply{pad(13,8)})
            put(a.tile("Save copy",res=R.drawable.ic_check){
                task("Saving copy",{
                    val name=(stem?:e.name.substringBeforeLast('.').take(48)+"-$suffix")+".$extension"
                    val collection=when(folder){
                        "Pictures"->MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        "Music"->MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        else->MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    }
                    val values=ContentValues().apply{
                        put(DISPLAY_NAME,name);put(MIME_TYPE,mime);put(RELATIVE_PATH,"$folder/Riffwren/");put(IS_PENDING,1)
                    }
                    val uri=resolver.insert(collection,values)?:fail("Could not create a copy. Check free space.")
                    var published=false
                    try{
                        resolver.openFileDescriptor(uri,"rw")?.use{write(it.fileDescriptor)}
                            ?:fail("Could not write to $folder/Riffwren.")
                        checkRunning()
                        values.clear();values.put(IS_PENDING,0)
                        published=resolver.update(uri,values,null,null)==1
                        if(!published)fail("Could not finish saving the copy.")
                    }finally{
                        if(!published)runCatching{resolver.delete(uri,null,null)}
                    }
                }){
                    a.popup("Saved to $folder/Riffwren")
                    if(folder!="Pictures")a.refresh()
                }
            })
            put(a.tile("Cancel"){})
        }
    }

    private fun <T> task(title:String,work:()->T,cancellable:Boolean=true,done:(T)->Unit){
        a.sheet(title){put(ProgressBar(a));if(cancellable)put(a.label("Press Back to cancel",14,a.palette.muted).apply{pad(13,8)})}
        val progress=a.dialog?:return
        progress.setCancelable(cancellable)
        progress.setCanceledOnTouchOutside(cancellable)
        var completed=false
        val job=worker.submit{
            val result=runCatching(work)
            a.runOnUiThread{
                if(a.isDestroyed||a.isFinishing||cancellable&&!progress.isShowing)return@runOnUiThread
                completed=true
                progress.dismiss()
                result.onSuccess(done).onFailure{
                    a.popup(when(it){
                        is ExportError->it.message.orEmpty()
                        is SecurityException->"Access denied. Reconnect the folder."
                        is OutOfMemoryError->"Not enough memory to process this file."
                        else->"Could not finish. Check file access, format support and free space."
                    })
                }
            }
        }
        if(cancellable)progress.setOnDismissListener{
            if(a.dialog===progress)a.dialog=null
            if(!completed)job.cancel(true)
        }
    }
}
