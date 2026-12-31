package dev.zoop.player

import android.content.SharedPreferences
import java.nio.ByteBuffer
import kotlin.math.*

/** Immutable snapshots, in half dB steps. The render thread never reads preferences. */
internal data class MusicEq(val enabled:Boolean=false,val preamp:Int=0,val bands:List<Int> = List(10){0}){
    companion object {
        val hz=intArrayOf(31,63,125,250,500,1000,2000,4000,8000,16000)
        fun read(p:SharedPreferences)=MusicEq(p.getBoolean("music.eq",false),
            p.getInt("music.preamp",0).coerceIn(-24,24),
            List(hz.size){p.getInt("music.band$it",0).coerceIn(-24,24)})
    }
    fun save(p:SharedPreferences){
        val edit=p.edit().putBoolean("music.eq",enabled).putInt("music.preamp",preamp)
        bands.forEachIndexed{i,v->edit.putInt("music.band$i",v)}
        edit.apply()
    }
    val active get()=enabled&&(preamp!=0||bands.any{it!=0})

    // LibVLC has its own band centres. Interpolate on the logarithmic frequency axis.
    fun at(freq:Float):Float{
        val i=hz.indexOfFirst{it>=freq}
        if(i<0)return bands.last()/2f
        if(i==0)return bands.first()/2f
        val mix=ln(freq/hz[i-1])/ln(hz[i].toFloat()/hz[i-1])
        return (bands[i-1]+mix*(bands[i]-bands[i-1]))*.5f
    }
}

/** Peaking biquads in transposed direct form II, with independent delay lines per channel. */
private class Peak(hz:Int,db:Double,rate:Int,channels:Int){
    private val z1=DoubleArray(channels)
    private val z2=DoubleArray(channels)
    private val w=2*PI*hz/rate
    private val gain=10.0.pow(db/40)
    private val alpha=sin(w)/(2*1.414)
    private val a0=1+alpha/gain
    private val a1=-2*cos(w)/a0
    private val a2=(1-alpha/gain)/a0
    private val b0=(1+alpha*gain)/a0
    private val b2=(1-alpha*gain)/a0
    fun filter(x:Double,c:Int):Double{
        val y=b0*x+z1[c]
        z1[c]=a1*(x-y)+z2[c]
        z2[c]=b2*x-a2*y
        return y
    }
}

private class FilterBank(eq:MusicEq,rate:Int,channels:Int){
    private val scale=10.0.pow(eq.preamp/40.0)
    private val filters=MusicEq.hz.indices.mapNotNull{i->
        val f=MusicEq.hz[i]
        if(f*2>=rate||eq.bands[i]==0)null else Peak(f,eq.bands[i]*.5,rate,channels)
    }.toTypedArray()
    fun sample(x:Double,c:Int):Double{
        var value=x*scale
        for(filter in filters)value=filter.filter(value,c)
        // Soft knee keeps amplified peaks in the PCM16 range without integer wrap.
        val over=abs(value)-28672.0
        if(over<=0)return value
        return (28672.0+4095.0*over/(4095.0+over)).withSign(value)
    }
}

internal class MusicFilter {
    @Volatile var target:MusicEq?=null
    private var applied:MusicEq?=null
    private var bank:FilterBank?=null
    private var previous:FilterBank?=null
    private var ramp=0
    private var fresh=true
    fun reset(){
        bank=null;previous=null;applied=null;ramp=0;fresh=true
    }
    // Called after Gain has written the output. Absolute access keeps its buffer position intact.
    fun process(pcm:ByteBuffer,rate:Int,channels:Int){
        val eq=target
        if(eq==null&&applied==null&&ramp==0)return
        if(rate<=0||channels<=0)return
        val frames=(rate/125).coerceAtLeast(1)
        if(eq!==applied&&ramp==0){
            previous=bank
            bank=if(eq?.active==true)FilterBank(eq,rate,channels) else null
            applied=eq
            if(!fresh)ramp=frames
        }
        fresh=false
        val current=bank
        if(current==null&&ramp==0)return
        var offset=pcm.position()
        while(offset+channels*2<=pcm.limit()){
            val blend=ramp.toDouble()/frames
            for(c in 0 until channels){
                val x=pcm.getShort(offset).toDouble()
                val y=current?.sample(x,c)?:x
                val value=if(ramp==0)y else y+((previous?.sample(x,c)?:x)-y)*blend
                pcm.putShort(offset,value.roundToInt().coerceIn(-32768,32767).toShort())
                offset+=2
            }
            if(ramp>0&&--ramp==0)previous=null
        }
    }
}
