@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.PersonDetail
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 人物详情页（设计书 §4.4）：个人信息 + 简介 + 代表作（电影/剧集/综艺分行）。
 * 数据源 /v1/person/detail；由 vm.loadPerson(id) 预加载，进入时读 personDetail flow。
 * 遥控器：代表作卡片可聚焦、OK 进作品详情；返回键由 MainActivity BackHandler 处理。
 */
@Composable
fun PersonDetailScreen(
    vm: MainViewModel,
    fallbackName: String,
    onOpenWork: (WorkItem) -> Unit,
    onBack: () -> Unit,
) {
    val state by vm.personDetail.collectAsState()

    Box(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        when {
            state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = TvSpec.Accent, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("正在加载人物资料…", color = TvSpec.Dim, fontSize = fs(18f))
                }
            }
            state.error != null || state.detail == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("人物信息暂不可用", color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(state.error ?: "", color = TvSpec.Dim, fontSize = fs(16f))
                    Spacer(Modifier.height(16.dp))
                    TvButton("返回", onClick = onBack)
                }
            }
            else -> PersonContent(detail = state.detail!!, fallbackName = fallbackName, onOpenWork = onOpenWork, onBack = onBack)
        }
    }
}

@Composable
private fun PersonContent(
    detail: PersonDetail,
    fallbackName: String,
    onOpenWork: (WorkItem) -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        // 顶部：返回 + 姓名
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvButton("返回", onClick = onBack)
            Spacer(Modifier.width(20.dp))
            Text(detail.name.ifBlank { fallbackName }, color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))

        // 资料行：头像 + meta + 简介
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            if (!detail.image.isNullOrBlank()) {
                AsyncImage(
                    model = detail.image,
                    contentDescription = detail.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 160.dp, height = 220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(TvSpec.Card),
                )
                Spacer(Modifier.width(20.dp))
            }
            Column(Modifier.weight(1f)) {
                val meta = buildList {
                    detail.knownFor?.let { add(it) }
                    detail.birthday?.let { add("生于 $it") }
                    detail.placeOfBirth?.let { add(it) }
                }.joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, color = TvSpec.AccentLight, fontSize = fs(18f))
                Spacer(Modifier.height(10.dp))
                val bio = detail.biography
                if (!bio.isNullOrBlank()) {
                    Text(
                        bio,
                        color = TvSpec.Dim,
                        fontSize = fs(17f),
                        lineHeight = 26.sp,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text("暂无人物简介", color = TvSpec.Dim, fontSize = fs(17f))
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // 代表作三行
        val rows = listOf(
            "电影作品" to detail.movies,
            "剧集作品" to detail.series,
            "综艺 / 动画" to detail.variety,
        ).filter { it.second.isNotEmpty() }

        if (rows.isEmpty()) {
            Text("暂无代表作信息", color = TvSpec.Dim, fontSize = fs(20f))
        } else {
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.fillMaxSize().focusGroup(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(rows, key = { it.first }) { (title, works) ->
                    Column {
                        Text(title, color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(TvSpec.CardSpacing),
                            contentPadding = PaddingValues(vertical = 4.dp),
                        ) {
                            items(works, key = { it.itemKey }) { work -> PersonWorkCard(work, onClick = { onOpenWork(work) }) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonWorkCard(work: WorkItem, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .width(150.dp)
            .clip(RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .border(2.dp, if (focused) TvSpec.Accent else TvSpec.Border, RoundedCornerShape(10.dp))
            .background(TvSpec.Panel, RoundedCornerShape(10.dp))
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(200.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(TvSpec.Card),
            contentAlignment = Alignment.Center,
        ) {
            if (!work.poster.isNullOrBlank()) {
                AsyncImage(
                    model = work.poster,
                    contentDescription = work.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(work.title.take(1), color = TvSpec.Dim, fontSize = fs(40f))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(work.title, color = TvSpec.Text, fontSize = fs(15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val sub = listOfNotNull(work.year?.toString(), work.scoreText.takeIf { it.isNotBlank() }).joinToString(" · ")
        if (sub.isNotBlank()) Text(sub, color = TvSpec.Dim, fontSize = fs(13f), maxLines = 1)
    }
}
