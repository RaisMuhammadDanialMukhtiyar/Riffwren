package dev.zoop.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock

/** Only used on the serial thumbnail worker. VLC converts decoded frames to RV32 in memory. */
internal class SoftwarePreview {
    private external fun create():Long
    private external fun destroy(engine:Long)
    private external fun start(engine:Long,fd:Int,offset:Long,length:Long,option:String):Long
    private external fun state(job:Long):Int
    private external fun copy(job:Long,output:IntArray)
    private external fun stop(job:Long)
    private var engine=0L
    fun close(){if(engine!=0L){destroy(engine);engine=0L}}

    fun frame(app:Context,e:Entry,signal:CancellationSignal,mode:Int):Bitmap?{
        val uri=Uri.parse(e.uri)
        if(uri.scheme!="content"&&uri.scheme!="file")return null
        signal.throwIfCanceled()
        if(engine==0L){
            System.loadLibrary("vlcjni")
            System.loadLibrary("nyxpreview")
            engine=create()
            if(engine==0L)return null
        }
        val deadline=SystemClock.elapsedRealtime()+5500
        fun decode(u:Uri,at:Long):Bitmap?=runCatching{
            app.contentResolver.openAssetFileDescriptor(u,"r",signal)?.use{asset->
                val length=asset.length.takeIf{it>0}?:e.bytes.takeIf{it>0}?:return@use null
                val job=start(engine,asset.parcelFileDescriptor.fd,asset.startOffset,length,
                    if(at<=0)"" else ":start-time="+at/1000.0)
                if(job==0L)return@use null
                try{
                    while(SystemClock.elapsedRealtime()<deadline){
                        signal.throwIfCanceled()
                        val size=state(job)
                        if(size<0)break
                        if(size>0){
                            val w=size ushr 16
                            val h=size and 65535
                            val pixels=IntArray(w*h)
                            copy(job,pixels)
                            return@use Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
                        }
                        Thread.sleep(18)
                    }
                    null
                }finally{stop(job)}
            }
        }.getOrNull()
        val target=previewTime(e.lengthMs,mode)
        var dark:Bitmap?=null
        val sources=sequence{
            yield(uri)
            LocalMediaSource.alternate(app,uri)?.let{yield(it)}
        }
        for(u in sources){
            for(at in listOf(target,0L).distinct()){
                signal.throwIfCanceled()
                if(SystemClock.elapsedRealtime()>=deadline)return dark
                val frame=decode(u,at)?:continue
                if(mode!=0||frame.hasPicture())return frame
                dark=frame
                if(at>0&&e.lengthMs>target*2&&SystemClock.elapsedRealtime()<deadline){
                    signal.throwIfCanceled()
                    decode(u,e.lengthMs/2)?.takeIf{it.hasPicture()}?.let{return it}
                }
            }
        }
        return dark
    }
}

internal fun previewTime(duration:Long,mode:Int):Long = when(mode){
    1->0L
    2->duration.coerceAtLeast(0)/10
    3->duration.coerceAtLeast(0)/2
    else->if(duration>0)minOf(duration/10,3000L) else 1000L
}

// Treat blank lead-ins as a last resort. Avoid sending hardware bitmaps through getPixel.
internal fun Bitmap.hasPicture():Boolean{
    if(config==Bitmap.Config.HARDWARE){
        val readable=runCatching{copy(Bitmap.Config.ARGB_8888,false)}.getOrNull()?:return true
        return try{readable.hasPicture()}finally{readable.recycle()}
    }
    for(y in 1..5)for(x in 1..7){
        val color=getPixel(width*x/8,height*y/6)
        if(color ushr 24>0 && (color and 0x00f0f0f0)!=0)return true
    }
    return false
}
