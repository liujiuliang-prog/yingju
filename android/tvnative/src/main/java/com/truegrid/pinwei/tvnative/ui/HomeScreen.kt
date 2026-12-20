package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.truegrid.pinwei.tvnative.data.ContentRow
import com.truegrid.pinwei.tvnative.data.HomeState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 首页：多行横向海报墙
 * - 顶部品牌栏 + 分区标题
 * - 每行 LazyRow 横向滚动，焦点缩放由 PosterCard 处理
 * - 加载态/错误态/空态齐全
 */
@Composable
fun HomeScreen(
    vm: MainViewModel = viewModel(),
    onOpenDetail: (WorkItem) -> Unit,
) {
    val state by vm.home.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TvSpec.Bg),
    ) {
        when {
            state.loading -> LoadingState()
            state.error != null -> ErrorState(state.error!!) { vm.loadHome() }
            state.rows.isEmpty() -> EmptyState()
            else -> HomeContent(rows = state.rows, onOpenDetail = onOpenDetail)
        }
    }
}

@Composable
private fun HomeContent(rows: List<ContentRow>, onOpenDetail: (WorkItem) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = TvSpec.SafeHorizontal,
            vertical = TvSpec.SafeVertical,
        ),
        verticalArrangement = Arrangement.spacedBy(TvSpec.RowSpacing),
    ) {
        item { TopBar() }
        items(rows, key = { it.title }) { row ->
            PosterRow(row = row, onOpenDetail = onOpenDetail)
        }
        item { SpacerH(40.dp) }
    }
}

@Composable
private fun TopBar() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(bottom = 8.dp),
    ) {
        Box(
            Modifier
                .size(20.dp)
                .background(TvSpec.Accent, androidx.compose.foundation.shape.CircleShape)
        )
        Text(
            "品味",
            color = TvSpec.Text,
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "懂你的影视指南",
            color = TvSpec.Dim,
            fontSize = 16.sp,
            modifier = Modifier.padding(start = 8.dp, top = 8.dp),
        )
    }
}

@Composable
private fun PosterRow(row: ContentRow, onOpenDetail: (WorkItem) -> Unit) {
    Column {
        Text(
            text = row.title,
            color = TvSpec.Text,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(TvSpec.CardSpacing),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            items(row.items, key = { it.id }) { item ->
                PosterCard(item = item, onClick = { onOpenDetail(item) })
            }
        }
    }
}

@Composable
private fun LoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = TvSpec.Accent, modifier = Modifier.size(48.dp))
            SpacerH(16.dp)
            Text("正在加载精选…", color = TvSpec.Dim, fontSize = 20.sp)
        }
    }
}

@Composable
private fun ErrorState(msg: String, retry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("加载失败", color = TvSpec.Text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            SpacerH(8.dp)
            Text(msg, color = TvSpec.Dim, fontSize = 16.sp)
            SpacerH(16.dp)
            androidx.compose.material3.Button(onClick = retry) { Text("重试") }
        }
    }
}

@Composable
private fun EmptyState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("暂无推荐内容", color = TvSpec.Dim, fontSize = 24.sp)
    }
}

@Composable
private fun SpacerH(h: androidx.compose.ui.unit.Dp) {
    androidx.compose.foundation.layout.Spacer(Modifier.height(h))
}
