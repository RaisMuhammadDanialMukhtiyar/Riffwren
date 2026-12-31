package dev.zoop.player

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract as Docs
import android.provider.MediaStore
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** No path guesses or overwrites. Only delete a source after closing and re-reading its copy. */
internal object MediaTransfer {
    data class Receipt(val source:Entry,val destination:Uri,val moved:Boolean)
    private fun digest(stream:InputStream,output:OutputStream?=null):Pair<Long,ByteArray>{
        val sha=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(256*1024)
        var length=0L
        while(true){
            checkRunning()
            val n=stream.read(buffer)
            if(n<0)break
            if(n==0)continue
            output?.write(buffer,0,n)
            sha.update(buffer,0,n);length+=n
        }
        return length to sha.digest()
    }
    fun verify(input:InputStream,sink:OutputStream,readBack:()->InputStream,expected:Long){
        val written=sink.use{digest(input,it)}
        check(written.first>0&&(expected<=0||expected==written.first))
        val actual=readBack().use{digest(it)}
        check(actual.first==written.first && actual.second.contentEquals(written.second))
    }
    fun matches(input:InputStream,copy:InputStream):Boolean{
        val source=digest(input)
        val stored=digest(copy)
        return source.first>0&&source.first==stored.first&&source.second.contentEquals(stored.second)
    }
    fun paste(ctx:Context,tree:Uri,files:List<Entry>,move:Boolean):List<Receipt>{
        val resolver=ctx.contentResolver
        val parentId=Docs.getTreeDocumentId(tree)
        val folder=Docs.buildDocumentUriUsingTree(tree,parentId)
        val children=Docs.buildChildDocumentsUriUsingTree(tree,parentId)
        val names=mutableSetOf<String>()
        val ids=mutableSetOf<String>()
        checkNotNull(resolver.query(children,arrayOf(Docs.Document.COLUMN_DISPLAY_NAME,Docs.Document.COLUMN_DOCUMENT_ID),android.os.Bundle.EMPTY,null)).use{c->
            while(c.moveToNext()){
                names.add(c.getString(0).orEmpty().lowercase())
                ids.add(c.getString(1))
            }
        }
        val done=mutableListOf<Receipt>()
        for(e in files){
            if(Thread.currentThread().isInterrupted)break
            val uri=Uri.parse(e.uri)
            val device=uri.authority==MediaStore.AUTHORITY
            runCatching{
                require(e.name.isNotBlank()&&e.name.none{it=='/'||it=='\\'}&&e.name.lowercase() !in names)
                if(move&&!device){
                    check(Docs.isDocumentUri(ctx,uri))
                    check(ctx.checkUriPermission(uri,Process.myPid(),Process.myUid(),Intent.FLAG_GRANT_WRITE_URI_PERMISSION)==PackageManager.PERMISSION_GRANTED)
                }
                val mime=resolver.getType(uri)?:android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(e.ext.lowercase())?:"application/octet-stream"
                val out=checkNotNull(Docs.createDocument(resolver,folder,mime,e.name))
                val id=Docs.getDocumentId(out)
                check(id !in ids&&out!=uri)
                ids.add(id)
                names.add(e.name.lowercase())
                try{
                    checkNotNull(resolver.openInputStream(uri)).use{source->
                        verify(source,checkNotNull(resolver.openOutputStream(out,"w")),{checkNotNull(resolver.openInputStream(out))},e.bytes)
                    }
                }catch(failure:Throwable){
                    runCatching{Docs.deleteDocument(resolver,out)}
                    throw failure
                }
                val moved=move&&!device&&!Thread.currentThread().isInterrupted&&runCatching{Docs.deleteDocument(resolver,uri)}.getOrDefault(false)
                done.add(Receipt(e,out,moved))
            }
        }
        return done
    }
}
