package com.salman.tpauto

import android.content.Context

object Store {
    private const val PREF = "tpauto"
    // seq: winners, e.g. "ABCAB"; pots: "1317,1708,3088;...;" parallel to seq
    fun seq(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("seq", "") ?: ""

    fun pots(ctx: Context): MutableList<IntArray?> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("pots", "") ?: ""
        if (raw.isEmpty()) return mutableListOf()
        return raw.split(";").map { part ->
            val nums = part.split(",").mapNotNull { it.toIntOrNull() }
            if (nums.size == 3) intArrayOf(nums[0], nums[1], nums[2]) else null
        }.toMutableList()
    }

    fun addRound(ctx: Context, winner: Char, pot: IntArray?) {
        val s = seq(ctx) + winner
        val p = pots(ctx)
        while (p.size < s.length - 1) p.add(null)
        p.add(pot)
        save(ctx, s, p)
    }

    fun clear(ctx: Context) = save(ctx, "", mutableListOf())

    fun deleteLast(ctx: Context) {
        val s = seq(ctx)
        if (s.isEmpty()) return
        val p = pots(ctx)
        save(ctx, s.dropLast(1), p.dropLast(1))
    }

    fun csv(ctx: Context): String {
        val s = seq(ctx); val p = pots(ctx)
        val sb = StringBuilder("round,winner,potA_K,potB_K,potC_K\n")
        for (i in s.indices) {
            val pot = p.getOrNull(i)
            sb.append("${i + 1},${s[i]},${pot?.get(0) ?: ""},${pot?.get(1) ?: ""},${pot?.get(2) ?: ""}\n")
        }
        return sb.toString()
    }

    // prediction result se pehle log hoti hai, naya round aane par score hoti hai
    fun logPrediction(ctx: Context, pick: Char, atSeqLength: Int) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("pending_pick", pick.toString())
            .putInt("pending_at", atSeqLength).apply()
    }

    fun scorePending(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val pick = prefs.getString("pending_pick", null) ?: return
        val at = prefs.getInt("pending_at", -1)
        val s = seq(ctx)
        if (at < 0 || s.length <= at) return
        val hit = s[at].toString() == pick
        prefs.edit()
            .putInt("pred_total", prefs.getInt("pred_total", 0) + 1)
            .putInt("pred_hits", prefs.getInt("pred_hits", 0) + if (hit) 1 else 0)
            .remove("pending_pick").remove("pending_at").apply()
    }

    fun hitStats(ctx: Context): String {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val total = prefs.getInt("pred_total", 0)
        val hits = prefs.getInt("pred_hits", 0)
        if (total == 0) return "Prediction score: no scored predictions yet"
        val rate = hits.toDouble() / total
        val se = kotlin.math.sqrt(rate * (1 - rate) / total)
        val lo = maxOf(0.0, rate - 1.96 * se) * 100
        val hi = minOf(1.0, rate + 1.96 * se) * 100
        val edge = if (lo > 33.3) "Above 33.3% baseline" else "No real edge detected"
        return "Prediction score: $hits/$total (${(rate * 100).toInt()}%), " +
            "95% CI ${lo.toInt()}-${hi.toInt()}% vs 33.3% baseline\n$edge"
    }

    /** Record screen se parhi hui sequence (purana pehle) ko maujooda data se joro,
     *  overlap wala hissa duplicate nahi hoga. Kitne naye rounds jude, wo wapas karo. */
    fun mergeSequence(ctx: Context, record: String): Int {
        if (record.isEmpty()) return 0
        val s = seq(ctx)
        if (s.isEmpty()) {
            val p = mutableListOf<IntArray?>()
            while (p.size < record.length) p.add(null)
            save(ctx, record, p)
            return record.length
        }
        if (s.endsWith(record)) return 0
        // alignment: stored sequence ka aakhri hissa record mein dhoondo,
        // us ke baad wala hissa naye rounds hain
        var bestK = 0
        var bestEnd = -1
        val tail = s.takeLast(20)
        for (k in minOf(tail.length, record.length) downTo 3) {
            val idx = record.indexOf(tail.takeLast(k))
            if (idx >= 0) { bestK = k; bestEnd = idx + k; break }
        }
        if (bestEnd < 0) {
            // overlap ambiguous hai: guess karke save mat karo, gap mark karo
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putBoolean("merge_gap", true).apply()
            return 0
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean("merge_gap", false).apply()
        val fresh = record.drop(bestEnd)
        if (fresh.isEmpty()) return 0
        val p = pots(ctx)
        var ns = s
        for (ch in fresh) {
            ns += ch
            while (p.size < ns.length) p.add(null)
        }
        save(ctx, ns, p)
        scorePending(ctx)
        return fresh.length
    }

    private fun save(ctx: Context, s: String, p: List<IntArray?>) {
        val potStr = p.joinToString(";") { it?.joinToString(",") ?: "" }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("seq", s).putString("pots", potStr).apply()
    }
}

object Predictor {
    private val ABC = charArrayOf('A', 'B', 'C')

    private fun smooth(c: IntArray, alpha: Double = 1.0): DoubleArray {
        val t = c.sum() + alpha * 3
        return DoubleArray(3) { (c[it] + alpha) / t }
    }

    private fun freq(s: String): DoubleArray {
        val c = IntArray(3)
        s.forEach { c[ABC.indexOf(it)]++ }
        return smooth(c)
    }

    private fun markov(s: String, order: Int): DoubleArray {
        if (s.length <= order) return freq(s)
        val ctx = s.takeLast(order)
        val c = IntArray(3)
        for (i in order until s.length) {
            if (s.substring(i - order, i) == ctx) c[ABC.indexOf(s[i])]++
        }
        return if (c.sum() == 0) markov(s, order - 1) else smooth(c, 0.5)
    }

    private fun recent(s: String, n: Int): DoubleArray {
        val c = IntArray(3)
        s.takeLast(n).forEach { c[ABC.indexOf(it)]++ }
        return smooth(c, 0.5)
    }

    private fun potMethod(pot: IntArray?, low: Boolean): DoubleArray {
        if (pot == null) return doubleArrayOf(1.0 / 3, 1.0 / 3, 1.0 / 3)
        val total = pot.sum().toDouble()
        if (total <= 0) return doubleArrayOf(1.0 / 3, 1.0 / 3, 1.0 / 3)
        val out = DoubleArray(3)
        for (i in 0..2) {
            val share = pot[i] / total
            out[i] = (if (low) (1 - share) * (1 - share) else share * share) + 0.05
        }
        val t = out.sum()
        for (i in 0..2) out[i] /= t
        return out
    }

    private fun streakMethod(s: String): DoubleArray {
        if (s.isEmpty()) return doubleArrayOf(1.0/3, 1.0/3, 1.0/3)
        val last = s.last()
        var cont = 0; var tot = 0
        for (i in 1 until s.length) {
            if (s[i - 1] == last) { tot++; if (s[i] == last) cont++ }
        }
        val pCont = if (tot > 0) (cont + 1.0) / (tot + 2.0) else 1.0 / 3
        val base = freq(s)
        val rest = (0..2).filter { ABC[it] != last }.sumOf { base[it] }
        return DoubleArray(3) { i ->
            if (ABC[i] == last) pCont
            else (1 - pCont) * if (rest > 0) base[i] / rest else 0.5
        }
    }

    private fun gapMethod(s: String): DoubleArray {
        if (s.isEmpty()) return doubleArrayOf(1.0/3, 1.0/3, 1.0/3)
        val gaps = DoubleArray(3) { i ->
            val idx = s.lastIndexOf(ABC[i])
            if (idx < 0) s.length.toDouble() else (s.length - idx).toDouble()
        }
        val out = DoubleArray(3) { gaps[it] * gaps[it] + 1 }
        val t = out.sum()
        for (i in 0..2) out[i] /= t
        return out
    }

    private fun lagMethod(s: String): DoubleArray {
        if (s.length < 8) return freq(s)
        var bestLag = 3; var bestRate = -1.0
        for (lag in 2..6) {
            var hit = 0; var tot = 0
            for (i in lag until s.length) { tot++; if (s[i] == s[i - lag]) hit++ }
            val rate = if (tot > 0) hit.toDouble() / tot else 0.0
            if (rate > bestRate) { bestRate = rate; bestLag = lag }
        }
        val c = IntArray(3)
        val target = s[s.length - bestLag]
        c[ABC.indexOf(target)] = 3
        return smooth(c, 1.0)
    }

    /** Returns calibrated probabilities for A, B, C.
     *  Har method ko purane data par walk-forward backtest karke wazan milta hai:
     *  jo method sahi sabit ho us ki baat zyada, jo fail ho us ki kam. */
    fun predict(seq: String, currentPot: IntArray?): DoubleArray {
        val methodFns: List<Pair<String, (String) -> DoubleArray>> = listOf(
            "freq" to { s -> freq(s) },
            "mk1" to { s -> markov(s, 1) },
            "mk2" to { s -> markov(s, 2) },
            "mk3" to { s -> markov(s, 3) },
            "recent10" to { s -> recent(s, 10) },
            "recent20" to { s -> recent(s, 20) },
            "streak" to { s -> streakMethod(s) },
            "lag" to { s -> lagMethod(s) }
        )
        val out = DoubleArray(3)
        var wsum = 0.0
        for ((_, fn) in methodFns) {
            var hit = 0; var tot = 0
            if (seq.length > 10) {
                for (t in 8 until seq.length) {
                    val p = fn(seq.substring(0, t))
                    val best = p.indices.maxByOrNull { p[it] } ?: 0
                    tot++
                    if (ABC[best] == seq[t]) hit++
                }
            }
            val acc = if (tot > 0) hit.toDouble() / tot else 1.0 / 3
            val w = 0.15 + maxOf(0.0, acc - 1.0 / 3) * 3
            val p = fn(seq)
            wsum += w
            for (i in 0..2) out[i] += w * p[i]
        }
        if (currentPot != null) {
            val low = potMethod(currentPot, true)
            val high = potMethod(currentPot, false)
            wsum += 0.9
            for (i in 0..2) out[i] += 0.6 * low[i] + 0.3 * high[i]
        }
        for (i in 0..2) out[i] /= wsum
        var shrink = seq.length.toDouble() / (seq.length + 80)
        if (currentPot != null && shrink < 0.25) shrink = 0.25
        for (i in 0..2) out[i] = 1.0 / 3 + (out[i] - 1.0 / 3) * shrink
        // kam data par zyada confidence jhooti hoti hai, cap lagao
        val cap = when {
            seq.length < 30 -> 0.36
            seq.length < 60 -> 0.40
            else -> 0.50
        }
        val mx = out.max()
        if (mx > cap) {
            val excess = mx - cap
            val idx = out.indices.maxByOrNull { out[it] } ?: 0
            out[idx] = cap
            for (i in 0..2) if (i != idx) out[i] += excess / 2
        }
        return out
    }

    fun signal(seq: String, pred: DoubleArray): String {
        val sorted = pred.sortedDescending()
        val margin = (sorted[0] - sorted[1]) * 100
        return when {
            seq.length < 50 -> "WEAK (not enough data)"
            margin < 3 || sorted[0] * 100 < 36 -> "WEAK"
            margin < 8 -> "MEDIUM"
            else -> "STRONG"
        }
    }
}
