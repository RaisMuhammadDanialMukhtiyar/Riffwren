@file:Suppress("DEPRECATION")
package dev.zoop.player

import android.media.audiofx.*

/** Effects attach only to this player's AudioTrack. Some devices or passthrough routes
 * have no effects engine, so controls are discovered against the current session. */
internal class SoundTools(private val a:MainActivity){
    var musicEqualizer=false
    private var session=0
    private var eq:Equalizer?=null
    private var bass:BassBoost?=null
    private var spatial:Virtualizer?=null
    fun close(){
        listOfNotNull(eq,bass,spatial).forEach{runCatching{it.release()}}
        eq=null;bass=null;spatial=null;session=0
    }
    fun bind(id:Int,probe:Boolean=false){
        if(session!=id)close()
        if(id<=0)return
        session=id
        if(!musicEqualizer&&eq==null&&(probe||a.flag("eq")))eq=runCatching{Equalizer(0,id)}.getOrNull()
        if(bass==null&&(probe||a.flag("bass")))bass=runCatching{BassBoost(0,id)}.getOrNull()
        if(spatial==null&&(probe||a.flag("virtual")))spatial=runCatching{Virtualizer(0,id)}.getOrNull()
        runCatching{eq?.let{
            it.enabled=!musicEqualizer&&a.flag("eq")
            if(it.enabled)for(i in 0 until it.numberOfBands){
                val range=it.bandLevelRange
                it.setBandLevel(i.toShort(),a.prefs.getInt("band$i",0).coerceIn(range[0].toInt(),range[1].toInt()).toShort())
            }
        }}
        runCatching{bass?.apply{enabled=a.flag("bass");if(enabled&&strengthSupported)setStrength(a.prefs.getInt("bassAmount",400).toShort())}}
        runCatching{spatial?.apply{enabled=a.flag("virtual");if(enabled&&strengthSupported)setStrength(a.prefs.getInt("spaceAmount",400).toShort())}}
    }
    fun configure(gain:Gain){
        gain.normalize=a.flag("normalize")
        gain.balance=a.prefs.getInt("balance",0).coerceIn(-100,100)
        gain.mono=a.flag("mono")
    }
    fun show(id:Int,gain:Gain){
        bind(id,true)
        a.sheet("Sound effects"){
            put(a.onOff("Level volume automatically","normalize"){configure(gain);show(id,gain)})
            put(a.onOff("Mix stereo to mono","mono"){configure(gain);show(id,gain)})
            val balance=a.label("Stereo balance · ${gain.balance}").apply{pad(12)}
            put(balance)
            put(a.slider(gain.balance+100,200){value->
                gain.balance=value-100;a.set("balance",gain.balance)
                balance.text="Stereo balance · ${gain.balance}"
            }.apply{contentDescription="Stereo balance, left to right"})
            put(a.tile("Centre balance"){a.set("balance",0);configure(gain);show(id,gain)})
            put(a.label("Volume levelling and mixing require decoded PCM. Device effects depend on the active audio output.",14,a.palette.muted).apply{pad(12)})
            if(eq==null&&bass==null&&spatial==null)
                put(a.label("No device effects available. Start playback or try a different output.",14,a.palette.muted).apply{pad(12)})
            if(!musicEqualizer)eq?.let{effect->
                put(a.onOff("Equalizer","eq"){show(id,gain)})
                if(a.flag("eq"))runCatching{
                    val min=effect.bandLevelRange.first().toInt()
                    val max=effect.bandLevelRange.last().toInt()
                    for(i in 0 until effect.numberOfBands){
                        val band=i.toShort()
                        val freq="${effect.getCenterFreq(band)/1000} Hz"
                        val value=effect.getBandLevel(band).toInt()
                        val label=a.label("$freq · ${value/100f} dB").apply{pad(12,4)}
                        put(label)
                        put(a.slider(value-min,max-min){step->
                            val level=step+min
                            label.text="$freq · ${level/100f} dB"
                            runCatching{effect.setBandLevel(band,level.toShort());a.set("band$i",level)}
                        }.apply{contentDescription=freq})
                    }
                    put(a.tile("Flatten equalizer"){
                        for(i in 0 until runCatching{effect.numberOfBands.toInt()}.getOrDefault(0))a.set("band$i",0)
                        show(id,gain)
                    })
                }
            }
            bass?.let{effect->
                put(a.onOff("Bass boost","bass"){show(id,gain)})
                if(a.flag("bass")&&runCatching{effect.strengthSupported}.getOrDefault(false))
                    put(a.slider(a.prefs.getInt("bassAmount",400),1000){value->
                        runCatching{effect.setStrength(value.toShort());a.set("bassAmount",value)}
                    }.apply{contentDescription="Bass boost strength"})
            }
            spatial?.let{effect->
                put(a.onOff("Virtual surround","virtual"){show(id,gain)})
                if(a.flag("virtual")&&runCatching{effect.strengthSupported}.getOrDefault(false))
                    put(a.slider(a.prefs.getInt("spaceAmount",400),1000){value->
                        runCatching{effect.setStrength(value.toShort());a.set("spaceAmount",value)}
                    }.apply{contentDescription="Virtual surround strength"})
            }
        }
    }
}
