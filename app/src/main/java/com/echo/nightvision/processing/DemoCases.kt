package com.echo.nightvision.processing

import kotlin.math.*
import kotlin.random.Random

/** Deterministic, offline teaching cases with aligned clean ground truth.
 * These are synthetic targets, not photographs or precomputed output.
 */
object DemoCases {
    enum class Kind(val title:String,val mode:ProcessingMode) {
        DARK("低照度 · 全局偏暗",ProcessingMode.ENHANCE),
        LOW_CONTRAST("低对比度 · 局部增强",ProcessingMode.ENHANCE),
        UNEVEN("不均匀光照 · 同态滤波",ProcessingMode.RESTORE),
        GAUSSIAN("高斯噪声 · 空间滤波",ProcessingMode.RESTORE),
        IMPULSE("椒盐噪声 · 中值滤波",ProcessingMode.RESTORE),
        CHROMA("色度噪声 · YCbCr",ProcessingMode.RESTORE),
        CAST("暖色偏色 · 白平衡",ProcessingMode.RESTORE),
        MOTION_X("水平拖影 · Wiener",ProcessingMode.RESTORE),
        MOTION_Y("垂直拖影 · Wiener",ProcessingMode.RESTORE),
        CLEAN("清晰对照 · 不应去模糊",ProcessingMode.RESTORE)
    }
    data class Case(val reference:PixelImage,val degraded:PixelImage)
    private fun rgb(r:Int,g:Int,b:Int)= (255 shl 24) or (r.coerceIn(0,255) shl 16) or (g.coerceIn(0,255) shl 8) or b.coerceIn(0,255)
    private fun target():PixelImage {
        val w=320; val h=224
        return PixelImage(w,h,IntArray(w*h) { i ->
            val x=i%w; val y=i/w
            // Neutral scene with broad isolated steps, window panes and repeated fine bars.
            val level=when {
                x in 26..118 && y in 25..93 -> if(x in 39..55 || x in 73..89 || y in 45..56) 214 else 72
                x in 160..289 && y in 25..93 -> if(y in 37..50 || y in 67..80 || x in 202..218) 205 else 75
                x in 26..139 && y in 125..195 -> if((x-26)/18%2==0) 210 else 65
                x in 165..289 && y in 125..195 -> if((y-125)/14%2==0) 205 else 70
                else -> 126
            }
            rgb(level,level,level)
        })
    }
    fun create(kind:Kind):Case {
        val ref=target(); val random=Random(2026)
        fun gaussian():Double = sqrt(-2*ln(random.nextDouble().coerceAtLeast(1e-10)))*cos(2*PI*random.nextDouble())
        val degraded=when(kind) {
            Kind.CLEAN -> ref
            Kind.MOTION_X -> RestorationDiagnostics.degradeMotion(ref,9,false)
            Kind.MOTION_Y -> RestorationDiagnostics.degradeMotion(ref,13,true)
            else -> PixelImage(ref.width,ref.height,IntArray(ref.pixels.size) { i ->
                val v=ref.pixels[i] and 255
                fun gray(d:Double)=d.roundToInt().let { rgb(it,it,it) }
                when(kind) {
                    Kind.DARK -> gray(v*.30)
                    Kind.LOW_CONTRAST -> gray(95+v*.28)
                    Kind.UNEVEN -> gray(v*(.20+.80*(i%ref.width).toDouble()/(ref.width-1)))
                    Kind.GAUSSIAN -> gray(v+gaussian()*16)
                    Kind.IMPULSE -> when(random.nextInt(100)) { in 0..3 -> rgb(0,0,0); in 4..7 -> rgb(255,255,255); else -> rgb(v,v,v) }
                    Kind.CHROMA -> { val n=(gaussian()*24).roundToInt(); rgb(v+n,v-(n*.4).roundToInt(),v+n/2) }
                    Kind.CAST -> rgb((v*1.18).roundToInt(),v,(v*.72).roundToInt())
                    else -> error("Unhandled sample")
                }
            })
        }
        return Case(ref,degraded)
    }
}
