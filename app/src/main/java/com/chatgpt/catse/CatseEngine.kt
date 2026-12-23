package com.chatgpt.catse

import kotlin.math.*

data class CatseBar(
    val time: String,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double
)
data class CatseInstrument(val symbol: String, val bars: List<CatseBar>)
data class HorizonResult(
    val horizon: Int,
    val baselineAuc: Double?,
    val catseAuc: Double?,
    val baselineBrier: Double?,
    val catseBrier: Double?,
    val baselineAccuracy: Double?,
    val catseAccuracy: Double?,
    val testN: Int,
    val baselineAucCi: String,
    val catseAucCi: String,
    val permutationP: Double?,
    val fdrQ: Double?,
    val catseNetReturnBps: Double?,
    val baselineNetReturnBps: Double?
)
data class CatseReport(
    val alignedBars: Int,
    val start: String,
    val end: String,
    val returnCorrelation: String,
    val pathSignature: String,
    val leadLag: String,
    val wasserstein: String,
    val eventClustering: String,
    val smtEvents: Int,
    val volatilityRegimes: String,
    val horizons: List<HorizonResult>,
    val warnings: List<String>
)

/**
 * CATSE v2 research engine. All features are computed from aligned historical bars.
 * Each prediction row uses data available at its timestamp only; labels are future NQ returns.
 */
object CatseEngine {
    private data class Sample(val xBase: DoubleArray, val xFull: DoubleArray, val y: Int, val index: Int, val futureReturn: Double)

    fun analyze(es: CatseInstrument, nq: CatseInstrument, ym: CatseInstrument, roundTripCostBps: Double = 1.0): CatseReport {
        require(roundTripCostBps >= 0.0) { "Transaction cost cannot be negative." }
        val e = es.bars.associateBy { it.time }
        val n = nq.bars.associateBy { it.time }
        val y = ym.bars.associateBy { it.time }
        val times = e.keys.intersect(n.keys).intersect(y.keys).sorted()
        require(times.size >= 500) { "Only ${times.size} common timestamps. CATSE v2 needs at least 500 aligned one-minute bars for a minimally useful research run." }
        val eb = times.map { e.getValue(it) }; val nb = times.map { n.getValue(it) }; val yb = times.map { y.getValue(it) }
        val er = returns(eb); val nr = returns(nb); val yr = returns(yb)
        val corrText = "ES/NQ ${fmt(corr(er,nr))} • ES/YM ${fmt(corr(er,yr))} • NQ/YM ${fmt(corr(nr,yr))}"
        val area = signatureArea(er, nr, yr, er.size, er.size)
        val lag = leadLag(er, nr, yr)
        val wass = wasserstein(er.takeLast(min(500, er.size)), nr.takeLast(min(500, nr.size)))
        val cluster = eventClustering(nr)
        val smt = smtCount(eb, nb, yb)
        val rawHorizons = listOf(5, 15, 30).map { h -> validate(eb, nb, yb, er, nr, yr, h, roundTripCostBps) }
        val qValues = benjaminiHochberg(rawHorizons.map { it.permutationP })
        val horizons = rawHorizons.mapIndexed { index, result -> result.copy(fdrQ = qValues[index]) }
        val warnings = mutableListOf<String>()
        if (times.size < 3000) warnings += "Short sample: results may be unstable and should be treated as preliminary."
        if (horizons.any { (it.catseAuc ?: .5) <= (it.baselineAuc ?: .5) }) warnings += "CATSE does not outperform the baseline at every horizon. Do not assume an incremental edge."
        warnings += "Minute bars are aligned by exact timestamp intersection. Missing minutes are not forward-filled."
        warnings += "Walk-forward split is chronological with a horizon-sized purge at the train/test boundary."
        warnings += "Reported returns are simplified directional returns less the user-entered round-trip cost; they do not model queue position, spread dynamics, market impact or partial fills."
        warnings += "SMT is represented by rolling relative-extreme divergence features; it is a benchmark proxy, not a full discretionary ICT/SMT implementation."
        return CatseReport(times.size, times.first(), times.last(), corrText, fmt(area), lag, fmt(wass), cluster, smt, volatilityRegimeSummary(nr), horizons, warnings)
    }

    private fun validate(es: List<CatseBar>, nq: List<CatseBar>, ym: List<CatseBar>, er: List<Double>, nr: List<Double>, yr: List<Double>, h: Int, cost: Double): HorizonResult {
        val samples = mutableListOf<Sample>()
        val lookback = 30
        for (i in lookback until nq.size - h) {
            val base = baselineFeatures(es, nq, ym, er, nr, yr, i)
            val full = base + signatureFeatures(er, nr, yr, i) + temporalFeatures(er, nr, yr, i) + eventFeatures(nr, i) + smtFeatures(es, nq, ym, i)
            val future = ln(nq[i+h].close / nq[i].close)
            samples += Sample(base, full, if (future > 0) 1 else 0, i, future)
        }
        require(samples.size >= 250) { "Not enough samples for the ${h}-minute horizon." }
        val split = (samples.size * .70).toInt()
        val trainEnd = split - h
        val train = samples.take(trainEnd)
        val test = samples.drop(split)
        require(train.size >= 100 && test.size >= 50) { "Insufficient train/test observations for horizon $h." }
        val baseModel = fit(train.map { it.xBase }.toTypedArray(), train.map { it.y }.toIntArray())
        val fullModel = fit(train.map { it.xFull }.toTypedArray(), train.map { it.y }.toIntArray())
        val bp = test.map { predict(baseModel, it.xBase) }
        val cp = test.map { predict(fullModel, it.xFull) }
        val labels = test.map { it.y }
        val bAuc = auc(labels, bp); val cAuc = auc(labels, cp)
        val bBrier = brier(labels, bp); val cBrier = brier(labels, cp)
        val bAcc = accuracy(labels, bp); val cAcc = accuracy(labels, cp)
        val bRet = netReturn(test, bp, cost); val cRet = netReturn(test, cp, cost)
        return HorizonResult(h, bAuc, cAuc, bBrier, cBrier, bAcc, cAcc, test.size,
            bootstrapCi(labels, bp, 120), bootstrapCi(labels, cp, 120),
            permutationP(labels, cp, cAuc ?: .5, 120), null, cRet, bRet)
    }

    private fun baselineFeatures(es: List<CatseBar>, nq: List<CatseBar>, ym: List<CatseBar>, er: List<Double>, nr: List<Double>, yr: List<Double>, i: Int): DoubleArray {
        fun sum(v: List<Double>, end: Int, count: Int) = v.subList(max(0,end-count),end).sum()
        fun sd(v: List<Double>, end: Int, count: Int): Double { val a=v.subList(max(0,end-count),end); val m=a.average(); return sqrt(a.sumOf{(it-m).pow(2)}/max(1,a.size)) }
        val r = nr[i-1]
        val range = (nq[i].high - nq[i].low) / nq[i].close
        val emaFast = sum(nr, i, 5); val emaSlow = sum(nr, i, 15)
        return doubleArrayOf(r, sum(nr,i,5), sum(nr,i,15), sum(nr,i,30), sd(nr,i,15), sd(nr,i,30),
            sum(er,i,5), sum(yr,i,5), sum(er,i,15), sum(yr,i,15), range,
            (nq[i].close-nq[i-5].close)/nq[i].close, emaFast-emaSlow)
    }

    // Discrete path signature levels 1-3 on 3D normalized return paths over 15 bars.
    private fun signatureFeatures(er: List<Double>, nr: List<Double>, yr: List<Double>, i: Int): DoubleArray {
        val a=er.subList(i-15,i); val b=nr.subList(i-15,i); val c=yr.subList(i-15,i)
        val scale = listOf(a,b,c).map { v -> max(1e-12, sqrt(v.sumOf{it*it}/v.size)) }
        val x=a.map{it/scale[0]}; val y=b.map{it/scale[1]}; val z=c.map{it/scale[2]}
        var px=0.0; var py=0.0; var pz=0.0
        val l2=DoubleArray(9); val l3=DoubleArray(27)
        for (k in x.indices) {
            val dx=x[k]; val dy=y[k]; val dz=z[k]
            val d=doubleArrayOf(dx,dy,dz)
            val old=doubleArrayOf(px,py,pz)
            val previousL2=l2.copyOf()
            for (u in 0..2) for (v in 0..2) {
                for (w in 0..2) {
                    val idx=u*9+v*3+w
                    l3[idx] += previousL2[u*3+v]*d[w] + 0.5*old[u]*d[v]*d[w] + (d[u]*d[v]*d[w])/6.0
                }
                l2[u*3+v] += old[u]*d[v] + 0.5*d[u]*d[v]
            }
            px+=dx; py+=dy; pz+=dz
        }
        val areaXY=l2[1]-l2[3]; val areaXZ=l2[2]-l2[6]; val areaYZ=l2[5]-l2[7]
        // Keep independent antisymmetric areas and selected third-order interaction terms.
        return doubleArrayOf(px,py,pz,areaXY,areaXZ,areaYZ,l3[1],l3[5],l3[9],l3[19],l3[23],l3[25])
    }

    private fun temporalFeatures(er: List<Double>, nr: List<Double>, yr: List<Double>, i: Int): DoubleArray {
        val out=mutableListOf<Double>()
        for (v in listOf(er,nr,yr)) for (lag in -3..3) if(lag!=0) {
            val x=mutableListOf<Double>(); val y=mutableListOf<Double>()
            val other=when(v){er->listOf(nr,yr);nr->listOf(er,yr);else->listOf(er,nr)}
            // Pair with the next market in a fixed, documented order.
            val w=other[0]
            for(k in max(1,i-30) until i) { val j=k+lag; if(j in 1 until i){x+=v[k];y+=w[j]} }
            out+=corr(x,y) ?: 0.0
        }
        val wa=wasserstein(er.subList(i-15,i),nr.subList(i-15,i)) ?: 0.0
        val wb=wasserstein(er.subList(i-15,i),yr.subList(i-15,i)) ?: 0.0
        return (out+listOf(wa,wb)).toDoubleArray()
    }

    private fun eventFeatures(r: List<Double>, i: Int): DoubleArray {
        val w=r.subList(i-30,i); val m=w.average(); val sd=max(1e-12,sqrt(w.sumOf{(it-m).pow(2)}/w.size))
        val z=(r[i-1]-m)/sd
        var intensity=0.0; var signed=0.0
        for(k in max(1,i-30) until i) { val zk=abs((r[k]-m)/sd); if(zk>1.5){val decay=exp(-(i-1-k)/6.0);intensity+=decay;signed+=sign(r[k])*decay} }
        return doubleArrayOf(z,intensity,signed,if(abs(z)>2.0)1.0 else 0.0)
    }

    private fun smtFeatures(es: List<CatseBar>, nq: List<CatseBar>, ym: List<CatseBar>, i: Int): DoubleArray {
        fun divergence(a:List<CatseBar>,b:List<CatseBar>):Double {
            val aa=a.subList(i-15,i); val bb=b.subList(i-15,i)
            val aHigh=aa.maxOf{it.high}; val bHigh=bb.maxOf{it.high}
            val aLow=aa.minOf{it.low}; val bLow=bb.minOf{it.low}
            val aBreak=if(a.last().high>=aHigh)1 else 0
            val bBreak=if(b.last().high>=bHigh)1 else 0
            val aDown=if(a.last().low<=aLow)1 else 0
            val bDown=if(b.last().low<=bLow)1 else 0
            return (aBreak-bBreak+aDown-bDown).toDouble()
        }
        return doubleArrayOf(divergence(nq,es),divergence(nq,ym))
    }

    private fun fit(x:Array<DoubleArray>, y:IntArray):DoubleArray {
        val p=x[0].size; val means=DoubleArray(p); val scales=DoubleArray(p)
        for(j in 0 until p){means[j]=x.map{it[j]}.average();scales[j]=max(1e-8,sqrt(x.sumOf{(it[j]-means[j]).pow(2)}/x.size))}
        val w=DoubleArray(p+1)
        repeat(350){step->
            val grad=DoubleArray(p+1)
            for(i in x.indices){var z=w[0];for(j in 0 until p)z+=w[j+1]*((x[i][j]-means[j])/scales[j]);val err=sigmoid(z)-y[i];grad[0]+=err;for(j in 0 until p)grad[j+1]+=err*((x[i][j]-means[j])/scales[j])}
            val lr=.08/sqrt(1.0+step*.02)
            w[0]-=lr*grad[0]/x.size
            for(j in 0 until p)w[j+1]-=lr*(grad[j+1]/x.size+.002*w[j+1])
        }
        return doubleArrayOf(*w,*means,*scales)
    }
    private fun predict(model:DoubleArray,x:DoubleArray):Double {
        val p=x.size; val w=model.copyOfRange(0,p+1); val means=model.copyOfRange(p+1,2*p+1);val scales=model.copyOfRange(2*p+1,3*p+1)
        var z=w[0];for(j in 0 until p)z+=w[j+1]*(x[j]-means[j])/scales[j];return sigmoid(z)
    }
    private fun sigmoid(x:Double)=1.0/(1.0+exp(-x.coerceIn(-30.0,30.0)))
    private fun returns(b:List<CatseBar>)=(1 until b.size).map{ln(b[it].close/b[it-1].close)}
    private fun corr(a:List<Double>,b:List<Double>):Double? {if(a.size!=b.size||a.size<3)return null;val x=a.average();val y=b.average();var c=0.0;var u=0.0;var v=0.0;for(i in a.indices){val dx=a[i]-x;val dy=b[i]-y;c+=dx*dy;u+=dx*dx;v+=dy*dy};val d=sqrt(u*v);return if(d>0)c/d else null}
    private fun signatureArea(a:List<Double>,b:List<Double>,c:List<Double>,end:Int,start:Int):Double? {if(end<=30)return null;val from=max(0,end-30);var x=0.0;var y=0.0;var z=0.0;var area=0.0;for(i in from until end){val nx=x+a[i];val ny=y+b[i];val nz=z+c[i];area+=(x*ny-y*nx)+(y*nz-z*ny)+(z*nx-x*nz);x=nx;y=ny;z=nz};return area/(2.0*(end-from))}
    private fun leadLag(a:List<Double>,b:List<Double>,c:List<Double>):String {var best=0.0;var desc="none";for((name,p) in listOf("ES/NQ" to (a to b),"ES/YM" to(a to c),"NQ/YM" to(b to c)))for(lag in -5..5)if(lag!=0){val x=mutableListOf<Double>();val y=mutableListOf<Double>();for(i in 1 until p.first.size){val j=i+lag;if(j in p.second.indices){x+=p.first[i];y+=p.second[j]}};val r=corr(x,y)?:continue;if(abs(r)>best){best=abs(r);desc="$name lag $lag • ${fmt(r)}"}};return desc}
    private fun wasserstein(a:List<Double>,b:List<Double>):Double? {if(a.isEmpty()||b.isEmpty())return null;val x=a.sorted();val y=b.sorted();val n=max(x.size,y.size);var s=0.0;for(i in 0 until n)s+=abs(x[(i*x.size/n).coerceAtMost(x.lastIndex)]-y[(i*y.size/n).coerceAtMost(y.lastIndex)]);return s/n}
    private fun eventClustering(r:List<Double>):String {if(r.size<30)return "N/A";val m=r.average();val sd=sqrt(r.sumOf{(it-m).pow(2)}/r.size);val flags=r.map{if(abs(it-m)>2*sd)1 else 0};var adjacent=0;for(i in 1 until flags.size)if(flags[i]==1&&flags[i-1]==1)adjacent++;val count=flags.sum();return "$count extreme bars • $adjacent adjacent pairs"}
    private fun smtCount(a:List<CatseBar>,b:List<CatseBar>,c:List<CatseBar>):Int {var count=0;for(i in 15 until a.size){val aa=a.subList(i-15,i);val bb=b.subList(i-15,i);val cc=c.subList(i-15,i);if((a[i].high>aa.maxOf{it.high}&&b[i].high<=bb.maxOf{it.high})||(a[i].low<aa.minOf{it.low}&&b[i].low>=bb.minOf{it.low})||(a[i].high>aa.maxOf{it.high}&&c[i].high<=cc.maxOf{it.high})||(a[i].low<aa.minOf{it.low}&&c[i].low>=cc.minOf{it.low}))count++};return count}
    private fun auc(y:List<Int>,p:List<Double>):Double? {
        val pos=y.count{it==1}; val neg=y.size-pos
        if(pos==0||neg==0)return null
        val order=p.indices.sortedBy{p[it]}
        var rankSum=0.0; var i=0
        while(i<order.size){var j=i+1;while(j<order.size&&p[order[j]]==p[order[i]])j++
            val avgRank=(i+1+j)/2.0
            for(k in i until j)if(y[order[k]]==1)rankSum+=avgRank
            i=j
        }
        return (rankSum-pos*(pos+1)/2.0)/(pos.toDouble()*neg)
    }
    private fun brier(y:List<Int>,p:List<Double>)=y.indices.map{(p[it]-y[it]).pow(2)}.average()
    private fun accuracy(y:List<Int>,p:List<Double>)=y.indices.count{(p[it]>=.5)==(y[it]==1)}.toDouble()/y.size
    private fun netReturn(s:List<Sample>,p:List<Double>,cost:Double):Double {var sum=0.0;for(i in s.indices){val side=if(p[i]>=.5)1 else -1;sum+=side*s[i].futureReturn*10000.0-cost};return sum/s.size}
    private fun bootstrapCi(y:List<Int>,p:List<Double>,b:Int):String {val vals=mutableListOf<Double>();val block=5;repeat(b){val yy=mutableListOf<Int>();val pp=mutableListOf<Double>();while(yy.size<y.size){val start=(0 until y.size).random();for(k in 0 until block){if(yy.size>=y.size)break;val j=(start+k)%y.size;yy+=y[j];pp+=p[j]}};auc(yy,pp)?.let{vals+=it}};if(vals.isEmpty())return "N/A";vals.sort();return "${fmt(vals[(.025*(vals.size-1)).toInt()])}–${fmt(vals[(.975*(vals.size-1)).toInt()])}"}
    private fun permutationP(y:List<Int>,p:List<Double>,observed:Double,b:Int):Double? {
        if(observed.isNaN())return null
        var exceed=0
        repeat(b){
            val block=5
            val starts=(y.indices step block).toList().shuffled()
            val shuffled=mutableListOf<Int>()
            for(start in starts)for(k in start until min(y.size,start+block))shuffled+=y[k]
            if((auc(shuffled,p)?:.5)>=observed)exceed++
        }
        return (exceed+1.0)/(b+1.0)
    }
    private fun benjaminiHochberg(p:List<Double?>):List<Double?> {
        val valid=p.mapIndexedNotNull{idx,v->v?.let{idx to it}}.sortedBy{it.second}
        val out=MutableList<Double?>(p.size){null}
        var running=1.0
        for(i in valid.indices.reversed()){
            val (idx,value)=valid[i]
            running=min(running,value*valid.size/(i+1.0))
            out[idx]=running.coerceIn(0.0,1.0)
        }
        return out
    }
    private fun volatilityRegimeSummary(r:List<Double>):String {
        if(r.size<60)return "Insufficient data"
        val vol=r.indices.mapNotNull{i->if(i>=20){val w=r.subList(i-20,i);sqrt(w.sumOf{it*it}/w.size)}else null}
        val cut=vol.sorted()[vol.size/2]
        val low=r.indices.filter{i->i>=20 && sqrt(r.subList(i-20,i).sumOf{it*it}/20.0)<=cut}.map{r[it]}
        val high=r.indices.filter{i->i>=20 && sqrt(r.subList(i-20,i).sumOf{it*it}/20.0)>cut}.map{r[it]}
        return "NQ low-vol bars: ${low.size}; high-vol bars: ${high.size} (rolling 20-bar realized-volatility median split)"
    }
    private fun fmt(x:Double?)=x?.let{String.format(java.util.Locale.US,"%.4f",it)}?:"N/A"
}
