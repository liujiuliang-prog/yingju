package com.truegrid.pinwei.tvnative.data

/**
 * 2.61-1：推荐出口端上二次闸门（与 worker_entry.py 的 _region_group_match / _lang_matrix_match 同源）。
 *
 * 口径（对应 liu 在 #10 8277144706 的线索）：
 * - 细项 countries 优先；**region 为 null 时允许以 countries 兜底判定**；
 * - 两者都缺失时严守硬约束剔除，不做无约束回退；
 * - wanted 为空（all）时不过滤；
 * - 与后端 2.54-14/15 出口三闸门口径一致，端上只做地区/语言复检，
 *   频道隔离与票数准入仍以后端出口为准，不在端上重复实现以免口径漂移。
 */
internal object RecoGate {

    /** 与后端 _REGION_GROUPS 一字不差（15 组：原 11 组 + 剧集 4 个单列桶）。 */
    val REGION_GROUPS: Map<String, Set<String>> = mapOf(
        "eu" to setOf(
            "EU", "GB", "FR", "DE", "IT", "ES", "NL", "SE", "NO", "DK", "FI", "PL",
            "CH", "AT", "BE", "PT", "IE", "GR", "CZ", "HU", "RO", "LU", "IS", "RS", "BG", "UA",
        ),
        "us" to setOf("US", "CA"),
        "cn" to setOf("CN"),
        "tw" to setOf("TW"),
        "hk" to setOf("HK"),
        "jp" to setOf("JP"),
        "kr" to setOf("KR"),
        "latam" to setOf(
            "LATAM", "MX", "BR", "AR", "CL", "CO", "PE", "VE", "EC", "BO", "PY", "UY",
            "CU", "DO", "HT", "GT", "HN", "SV", "NI", "CR", "PA", "PR", "BZ",
        ),
        "sea" to setOf("SEA", "TH", "VN", "ID", "MY", "SG", "PH", "MM", "KH", "LA", "BN", "TL"),
        "in" to setOf("IN"),
        "gb" to setOf("GB"),
        "es" to setOf("ES"),
        "th" to setOf("TH"),
        "it" to setOf("IT"),
    )

    val KNOWN_REGION_CODES: Set<String> = REGION_GROUPS.values.flatten().toSet()

    private fun parseParams(param: String): List<String> =
        param.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "all" }

    /**
     * 地区桶合集（OR）匹配：细项 countries 非空时只认细项（已与 region 自洽），
     * region 仅在细项缺失时兜底；wanted 含 other 时匹配不在任何已知组的条目。
     */
    fun regionGroupMatch(
        wanted: Collection<String>,
        workRegion: String?,
        workCountries: Collection<String>?,
    ): Boolean {
        val want = wanted.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (want.isEmpty()) return true
        val rawCodes = workCountries.orEmpty().map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        val codes = rawCodes.toMutableSet()
        var bucket = workRegion?.trim()?.lowercase().orEmpty()
        val useDetail = rawCodes.isNotEmpty()
        if (!useDetail && bucket.isNotEmpty()) {
            codes.add(bucket.uppercase())
            bucket = ""
        }
        for (w in want) {
            if (w == "other") {
                if ((codes intersect KNOWN_REGION_CODES).isEmpty()) return true
            } else {
                val group = REGION_GROUPS[w]
                if (group != null && (codes intersect group).isNotEmpty()) return true
                if (!useDetail && bucket == w) return true
            }
        }
        return false
    }

    /** 语言多选＝合集（OR）：所选桶与作品 lang_tags 有交集即命中；未选恒 true。 */
    fun langMatch(wanted: Collection<String>, workLangTags: Collection<String>?): Boolean {
        val want = wanted.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (want.isEmpty()) return true
        val avail = workLangTags.orEmpty().map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        return (want intersect avail).isNotEmpty()
    }

    /**
     * 推荐列表端上复检：仅在硬约束下推（region / langTags 非 all）时生效。
     * region=null 但 countries 命中 → 保留；无任何地区信息 → 剔除（不做无约束回退）。
     * 语言字段缺失时信任后端出口闸门（后端 reco_lang_match 会从原语言/产地派生），避免二次误剔。
     */
    fun filterHardConstraints(
        items: List<WorkItem>,
        regionParam: String,
        langParam: String,
    ): List<WorkItem> {
        val regions = parseParams(regionParam)
        val langs = parseParams(langParam)
        if (regions.isEmpty() && langs.isEmpty()) return items
        return items.filter { w ->
            (regions.isEmpty() || regionGroupMatch(regions, w.region, w.countryCodes)) &&
                (langs.isEmpty() || w.langTags == null || langMatch(langs, w.langTags))
        }
    }
}
