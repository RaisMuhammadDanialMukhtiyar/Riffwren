package dev.zoop.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.security.MessageDigest

/** App-private, disposable previews. Only accessed by worker threads. */
internal class ThumbnailCache(context:Context){
    private val app=context.applicationContext
    private val directory by lazy{File(app.cacheDir,"video-previews").apply{mkdirs()}}
    private val limit by lazy{minOf(192L*1024*1024,directory.usableSpace/40)}
    // Only the serial writer updates this estimate. Recount when it reaches the limit.
    private var bytes:Long?=null
    private fun file(key:String):File{
        val hash=MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return File(directory,Base64.encodeToString(hash,Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)+".jpg")
    }
    fun contains(key:String)=file(key).length()>0
    fun read(key:String):Bitmap?=runCatching{
        val f=file(key)
        if(!f.isFile)return null
        val result=BitmapFactory.decodeFile(f.path)?:return null
        val now=System.currentTimeMillis()
        if(now-f.lastModified()>86400000)f.setLastModified(now)
        result
    }.getOrNull()
    fun write(key:String,bitmap:Bitmap){
        runCatching{
            val f=file(key)
            val previous=f.length()
            val target=AtomicFile(f)
            val out=target.startWrite()
            try{
                check(bitmap.compress(Bitmap.CompressFormat.JPEG,88,out))
                target.finishWrite(out)
            }catch(error:Throwable){
                target.failWrite(out)
                throw error
            }
            val estimate=bytes?.let{it-previous+f.length()}
            bytes=if(estimate==null||estimate>limit)trim() else estimate
        }
    }
    fun remove(key:String){runCatching{file(key).delete()}}
    fun clear(){
        directory.listFiles()?.forEach{if(it.isFile)it.delete()}
        bytes=null
    }
    private fun trim():Long?{
        val files=directory.listFiles{f->f.extension=="jpg"}?:return null
        var bytes=files.sumOf{it.length()}
        if(bytes<=limit)return bytes
        // Avoid filesystem calls from the sort comparator for large libraries.
        for((f,_) in files.map{it to it.lastModified()}.sortedBy{it.second}){
            val size=f.length()
            if(f.delete())bytes-=size
            if(bytes<=limit*5/6)break
        }
        return bytes
    }
}
