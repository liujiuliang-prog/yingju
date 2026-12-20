package com.truegrid.pinwei.tvnative.data

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** 首页 UI 状态 */
data class HomeState(
    val loading: Boolean = true,
    val rows: List<ContentRow> = emptyList(),
    val error: String? = null,
)

class MainViewModel : ViewModel() {
    private val _home = MutableStateFlow(HomeState())
    val home: StateFlow<HomeState> = _home

    fun loadHome() {
        viewModelScope.launch {
            _home.value = HomeState(loading = true)
            try {
                // 首页精选 24 部作为主海报墙；再按 home/grid 的 slot 分一行"近期佳作"
                val curated = ApiClient.curated()
                val rows = mutableListOf<ContentRow>()
                if (curated.isNotEmpty()) {
                    rows += ContentRow("为你精选", curated)
                }
                try {
                    val grid = ApiClient.homeGrid()
                    val recent = grid.filter { it.slotKey == "recent" || it.slot?.contains("近期") == true }
                    if (recent.isNotEmpty()) rows += ContentRow("近期佳作", recent.take(24))
                } catch (_: Exception) {
                    // 第二行失败不影响主海报墙
                }
                _home.value = HomeState(loading = false, rows = rows)
            } catch (e: Exception) {
                _home.value = HomeState(loading = false, error = e.message ?: "加载失败")
            }
        }
    }
}
