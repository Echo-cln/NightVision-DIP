package com.echo.nightvision.processing

import kotlin.math.*

/** Conservative blind estimate for uniform horizontal/vertical linear motion.
 * A step edge convolved with a box PSF becomes a nearly constant-slope ramp.
 * Require repeated ramp widths and sharp edges in the perpendicular direction.
 * Ambiguous, diagonal, textureless or mixed blur is deliberately not inverted.
 */
object AutomaticRestoration {
    data class Motion(val length: Float, val angle: Float, val regularization: Float)
    data class Evidence(val motion: Motion?, val impulseFraction: Double, val colorNoise: Double,
                        val unevenLight: Boolean)

    fun inspect(image: PixelImage, stats: ImageStats): Evidence {
        val w = image.width; val h = image.height
        fun y(x: Int, row: Int): Double {
            val p = image.pixels[row*w+x]
            return .2126*((p ushr 16) and 255)+.7152*((p ushr 8) and 255)+.0722*(p and 255)
        }
        // Sample actual pixel lines (not resized, so lengths are original pixels).
        fun edgeWidths(vertical: Boolean): IntArray {
            val counts = IntArray(65)
            val lines = if (vertical) w else h
            val length = if (vertical) h else w
            if (length < 12) return counts
            for (line in 1 until lines-1 step max(1,lines/120)) {
                fun sample(i: Int) = if (vertical) y(line,i) else y(i,line)
                var i = 1
                while (i < length) {
                    val first = sample(i)-sample(i-1)
                    if (abs(first)<1.8) { i++; continue }
                    val sign = if(first>0) 1 else -1
                    var n=0; var sum=0.0; var peak=0.0; var minimum=Double.MAX_VALUE
                    while(i<length) {
                        val d=(sample(i)-sample(i-1))*sign
                        if(d<1.8) break
                        sum+=d; peak=max(peak,d); minimum=min(minimum,d); n++; i++
                    }
                    if(n in 1..64 && sum>=32 && minimum>=peak*.60) counts[n]++
                }
            }
            return counts
        }
        val x = edgeWidths(false); val v = edgeWidths(true)
        fun candidate(a:IntArray,b:IntArray): Int? {
            val k=(3..64).maxByOrNull { a[it] } ?: return null
            val support=(max(3,k-1)..min(64,k+1)).sumOf { a[it] }
            val broad=a.drop(3).sum()
            if(support<12 || support*2<broad || support<a[1]*2 || b[1]<8 ||
                b[1]<b.drop(3).sum()*2 || k>min(w,h)/3) return null
            if(k*min(1.0,896.0/max(w,h))<2.0) return null
            return k
        }
        val cx=candidate(x,v); val cy=candidate(v,x)
        val residual=stats.residualReference ?: 0.0
        val k=(.008+residual*.003).coerceIn(.008,.06).toFloat()
        val motion=when {
            cx!=null && cy==null -> Motion(cx.toFloat(),0f,k)
            cy!=null && cx==null -> Motion(cy.toFloat(),90f,k)
            else -> null
        }

        var impulses=0; var count=0; var chroma=0.0; var flat=0
        val step=max(1,sqrt(w.toDouble()*h/10000).toInt())
        fun channels(p:Int)=intArrayOf((p ushr 16) and 255,(p ushr 8) and 255,p and 255)
        for(row in 1 until h-1 step step) for(col in 1 until w-1 step step) {
            val neighbors=doubleArrayOf(y(col-1,row),y(col+1,row),y(col,row-1),y(col,row+1))
            val center=y(col,row)
            count++
            if(neighbors.maxOrNull()!!-neighbors.minOrNull()!!<25) {
                if(abs(center-neighbors.average())>65 && (center<15 || center>240)) impulses++
                if(abs(center-neighbors.average())<12) {
                    val c=channels(image.pixels[row*w+col])
                    val n=channels(image.pixels[row*w+col+1])
                    chroma+=abs((c[0]-c[1])-(n[0]-n[1]))+abs((c[2]-c[1])-(n[2]-n[1]))
                    flat++
                }
            }
        }
        val blocks=DoubleArray(4); val sizes=IntArray(4)
        for(row in 0 until h step step) for(col in 0 until w step step) {
            val b=(if(row<h/2) 0 else 2)+(if(col<w/2) 0 else 1)
            blocks[b]+=y(col,row); sizes[b]++
        }
        val means=blocks.indices.filter { sizes[it]>0 }.map { blocks[it]/sizes[it] }
        val uneven=means.size==4 && means.maxOrNull()!!-means.minOrNull()!!>40 && means.minOrNull()!!<85
        return Evidence(motion,impulses.toDouble()/max(1,count),chroma/max(1,flat),uneven)
    }
}
