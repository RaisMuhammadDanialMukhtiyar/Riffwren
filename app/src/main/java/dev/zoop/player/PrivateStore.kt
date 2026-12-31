package dev.zoop.player

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Private media lives outside MediaStore, the cache and Android backups.
 * Publish a complete, verified directory before asking to remove the source.
 * An interrupted move remains playable, with the original marked unconfirmed.
 */
internal class PrivateStore(context:Context){
    private val app=context.applicationContext
    private val resolver=app.contentResolver
    private val root get()=File(app.noBackupFilesDir,"private-media")
    companion object{
        private const val SOURCE="nyx-private"
        private val lock=Any()
        fun contains(e:Entry)=e.source==SOURCE
    }
    data class Item(val file:Entry,val original:Entry,val pending:Boolean)
    data class Approval(val item:Item,val uri:Uri)
    data class Transfer(
        val removed:MutableList<Entry> = mutableListOf(),
        val approvals:MutableList<Approval> = mutableListOf(),
        var incomplete:Int=0,
        var failed:Int=0
    )

    // No user- or provider-supplied name is ever used as an internal path.
    private fun filename(e:Entry)="media."+e.ext.lowercase().takeIf{it.matches(Regex("[a-z0-9]{1,12}"))}.orEmpty().ifEmpty{"bin"}
    private fun read(dir:File):Item{
        val info=JSONObject(File(dir,"info.json").readText())
        val original=Entry(info.getString("uri"),info.getString("name"),info.getString("folder"),
            info.getString("parent"),info.getBoolean("audio"),bytes=info.getLong("bytes"),source=info.getString("source"))
        val media=File(dir,filename(original))
        check(media.isFile&&media.length()==original.bytes&&original.bytes>0)
        val entry=Entry(Uri.fromFile(media).toString(),original.name,"Private","",original.audio,
            bytes=original.bytes,source=SOURCE)
        return Item(entry,original,!File(dir,"moved").exists())
    }
    private fun path(item:Item):File{
        val file=File(requireNotNull(Uri.parse(item.file.uri).path)).canonicalFile
        require(contains(item.file)&&file.parentFile?.parentFile==root.canonicalFile&&file.name==filename(item.original))
        check(file.isFile&&file.length()==item.file.bytes)
        return file
    }
    fun list():List<Item> = synchronized(lock){
        if(!root.exists())return@synchronized emptyList()
        val folders=checkNotNull(root.listFiles())
        // Only abandoned pre-verification copies have this suffix. Their originals were never removed.
        folders.filter{it.name.endsWith(".partial")}.forEach{it.deleteRecursively()}
        folders.filter{it.isDirectory&&!it.name.endsWith(".partial")}
            .mapNotNull{runCatching{read(it)}.getOrNull()}
            .sortedBy{it.file.name.lowercase()}
    }
    private fun copy(e:Entry):Item{
        check(root.isDirectory||root.mkdirs())
        if(e.bytes>0&&root.usableSpace in 1..e.bytes)throw IOException("Insufficient space")
        val id=UUID.randomUUID().toString()
        val temp=File(root,"$id.partial")
        val dir=File(root,id)
        check(temp.mkdir())
        try{
            val file=File(temp,filename(e))
            checkNotNull(resolver.openInputStream(Uri.parse(e.uri))).use{input->
                MediaTransfer.verify(input,file.outputStream(),file::inputStream,e.bytes)
            }
            FileOutputStream(file,true).use{it.fd.sync()}
            val meta=JSONObject().put("uri",e.uri).put("name",e.name).put("folder",e.folder)
                .put("parent",e.parent).put("audio",e.audio).put("source",e.source).put("bytes",file.length())
            File(temp,"info.json").outputStream().use{it.write(meta.toString().toByteArray());it.fd.sync()}
            checkRunning()
            check(temp.renameTo(dir))
            return read(dir)
        }finally{
            if(temp.exists())temp.deleteRecursively()
        }
    }
    private fun markMoved(item:Item){
        check(File(path(item).parentFile,"moved").createNewFile())
    }
    /** An earlier attempt may have been cancelled or the document ID reused.
     * Never remove a replacement file when finishing an interrupted move.
     */
    private fun sameSource(item:Item,uri:Uri)=path(item).inputStream().use{stored->
        checkNotNull(resolver.openInputStream(uri)).use{MediaTransfer.matches(it,stored)}
    }
    fun move(entries:List<Entry>):Transfer=synchronized(lock){
        val result=Transfer()
        val previous=list().filter{it.pending}.associateBy{it.original.uri}
        for(e in entries.distinctBy{it.uri}){
            checkRunning()
            val source=Uri.parse(e.uri)
            if(source.scheme!="content"||contains(e)){result.failed++;continue}
            var item=previous[e.uri]
            try{
                val media=source.authority==MediaStore.AUTHORITY
                if(!media&&!DocumentsContract.isDocumentUri(app,source)){result.failed++;continue}
                if(item==null)item=copy(e) else check(sameSource(item,source))
                checkRunning()
                if(media){
                    result.approvals.add(Approval(item,source))
                }else{
                    val removed=runCatching{DocumentsContract.deleteDocument(resolver,source)}.getOrDefault(false)
                    if(removed){
                        markMoved(item)
                        result.removed.add(e)
                    }else{
                        // A read-only DocumentsUI grant may still have an Android-managed
                        // MediaStore equivalent. Android must confirm deletion of that item.
                        val alt=LocalMediaSource.alternate(app,source)
                        if(alt?.authority==MediaStore.AUTHORITY&&sameSource(item,alt))result.approvals.add(Approval(item,alt))
                        else result.incomplete++
                    }
                }
            }catch(interrupted:InterruptedException){throw interrupted}
            catch(_:Exception){if(item==null)result.failed++ else result.incomplete++}
        }
        result
    }
    fun approved(requests:List<Approval>):List<Entry> = synchronized(lock){
        // Android completes createDeleteRequest before delivering RESULT_OK.
        requests.mapNotNull{request->
            runCatching{markMoved(request.item);request.item.original}.getOrNull()
        }
    }
    fun restore(items:List<Item>,tree:Uri):List<Entry> = synchronized(lock){
        val byUri=items.associateBy{it.file.uri}
        val copies=MediaTransfer.paste(app,tree,byUri.values.map{path(it);it.file},false)
        copies.mapNotNull{receipt->
            val item=byUri.getValue(receipt.source.uri)
            if(remove(item))item.file else null
        }
    }
    fun remove(item:Item):Boolean=synchronized(lock){
        val file=path(item)
        if(!file.delete())return@synchronized false
        val dir=checkNotNull(file.parentFile)
        File(dir,"moved").delete();File(dir,"info.json").delete();dir.delete()
        true
    }
}
