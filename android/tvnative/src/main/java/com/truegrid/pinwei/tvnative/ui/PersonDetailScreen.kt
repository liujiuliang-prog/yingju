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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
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
    // 2.54-17 根因 A：错误态可见首焦锚到「返回」按钮
    val errorBackReq = remember { FocusRequester() }
    val errorBackFocused = remember { mutableStateOf(false) }
    LaunchedEffect(state.error, state.detail) {
        if (state.error != null || state.detail == null) {
            anchorFocus(errorBackReq, isFocused = { errorBackFocused.value }, attempts = 12, intervalMs = 40L)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        when {
            state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = TvSpec.Text, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(t("person_loading"), color = TvSpec.Dim, fontSize = fs(18f))
                }
            }
            state.error != null || state.detail == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t("person_unavailable"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(I18n.localizeMessage(LocalUiLang.current, state.error), color = TvSpec.Dim, fontSize = fs(16f))
                    Spacer(Modifier.height(16.dp))
                    TvButton(
                        t("back"),
                        onClick = onBack,
                        focusRequester = errorBackReq,
                        onFocusChanged = { errorBackFocused.value = it },
                    )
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
    // 2.54-17 根因 A：覆盖层首帧锚定到顶部可见「返回」按钮，方向键可自然下行进入代表作
    val backReq = remember { FocusRequester() }
    val backFocused = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        anchorFocus(backReq, isFocused = { backFocused.value }, attempts = 16, intervalMs = 40L)
    }
    Column(Modifier.fillMaxSize()) {
        // 顶部：返回 + 姓名
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvButton(
                t("back"),
                onClick = onBack,
                focusRequester = backReq,
                onFocusChanged = { backFocused.value = it },
            )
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
                    detail.birthday?.let { add(t("person_born").replace("%s", it)) }
                    detail.placeOfBirth?.let { add(it) }
                }.joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, color = TvSpec.Text, fontSize = fs(18f))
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
                    Text(t("person_no_bio"), color = TvSpec.Dim, fontSize = fs(17f))
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // 代表作三行
        val rows = listOf(
            t("person_works_movie") to detail.movies,
            t("person_works_series") to detail.series,
            t("person_works_variety") to detail.variety,
        ).filter { it.second.isNotEmpty() }

        if (rows.isEmpty()) {
            Text(t("person_no_works"), color = TvSpec.Dim, fontSize = fs(20f))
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
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(10.dp))
            .background(TvSpec.Card, RoundedCornerShape(10.dp))
            .onFocusChanged { focused = it.isFocused }
            .clickableTvRequester(onClick = onClick)
            .padding(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(200.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(TvSpec.FocusBg),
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
        val sub = listOfNotNull(work.year?.toString(), work.scoreTextFor(LocalUiLang.current).takeIf { it.isNotBlank() }).joinToString(" · ")
        if (sub.isNotBlank()) Text(sub, color = TvSpec.Dim, fontSize = fs(13f), maxLines = 1)
    }
}
