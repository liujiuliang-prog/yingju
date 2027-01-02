package com.truegrid.pinwei.tvnative.ui

/**
 * 菜单确定性网格（L2 顶部横栏 / L3 浮层选项共用）：
 * - 排列与焦点边一律由 (row, col) 索引算出，绝不按实测坐标找「最近项」，从根上消除斜跳；
 * - 换行经过设计：在可用列数上界内取「从左上到最远项曼哈顿步数最小、并列末行最满」的列数，
 *   避免排不下才被动换行与末行孤项；
 * - 等宽列 + 末行左对齐，↑↓ 严格同列、←→ 严格同行，与 TvPosterGrid 的 chunked(columns) 同源。
 */
internal object MenuGrid {

    /**
     * 最小路径列数：rows = ceil(count / columns)，maxSteps = (rows-1) + (columns-1)。
     * 末行仅剩 1 项（孤项）时加惩罚，优先更均匀的列数。
     */
    fun bestColumns(count: Int, maxColumns: Int): Int {
        if (count <= 0) return 1
        val cap = maxColumns.coerceAtLeast(1).coerceAtMost(count)
        var best = cap
        var bestCost = Int.MAX_VALUE
        var bestEmpty = Int.MAX_VALUE
        for (c in 1..cap) {
            val rows = rowCount(count, c)
            val steps = (rows - 1) + (c - 1)
            val orphanPenalty = if (rows > 1 && count % c == 1) 3 else 0
            // 最小路径优先（steps 最少），并列时行数更少（少滚动、少出屏），再比末行填充度
            val cost = steps * 1000 + rows + orphanPenalty
            val empty = rows * c - count
            if (cost < bestCost || (cost == bestCost && empty < bestEmpty)) {
                bestCost = cost
                bestEmpty = empty
                best = c
            }
        }
        return best
    }

    fun rowCount(count: Int, columns: Int): Int =
        if (count <= 0 || columns <= 0) 0 else (count + columns - 1) / columns

    fun rowOf(index: Int, columns: Int): Int = index / columns

    fun columnOf(index: Int, columns: Int): Int = index % columns

    fun indexAt(row: Int, column: Int, columns: Int, count: Int): Int? {
        val idx = row * columns + column
        return idx.takeIf { row >= 0 && column >= 0 && column < columns && idx in 0 until count }
    }

    /** 严格同列或同行移动，dRow / dCol 恰有一个为 0；越界返回 null（不折返、不斜跳） */
    fun neighbor(index: Int, columns: Int, count: Int, dRow: Int, dCol: Int): Int? {
        if (index !in 0 until count || columns <= 0) return null
        require((dRow == 0) != (dCol == 0))
        return indexAt(rowOf(index, columns) + dRow, columnOf(index, columns) + dCol, columns, count)
    }

    /** 跨级列映射：按触发项在源网格中的列等比例映射到目标列，保证落点在物理正下方 */
    fun entryColumn(triggerIndex: Int, sourceColumns: Int, targetColumns: Int): Int {
        if (sourceColumns <= 0 || targetColumns <= 0) return 0
        val srcCol = columnOf(triggerIndex.coerceAtLeast(0), sourceColumns)
        return (srcCol * targetColumns / sourceColumns).coerceIn(0, targetColumns - 1)
    }

    /** 由可用宽度、最小可读项宽与间距推出列数上界 */
    fun maxColumns(availableDp: Float, minItemDp: Float, gapDp: Float): Int {
        if (availableDp <= 0f || minItemDp <= 0f) return 1
        return ((availableDp + gapDp) / (minItemDp + gapDp)).toInt().coerceAtLeast(1)
    }
}
