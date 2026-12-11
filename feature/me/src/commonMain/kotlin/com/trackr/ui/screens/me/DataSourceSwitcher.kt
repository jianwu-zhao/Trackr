package com.trackr.ui.screens.me

import com.trackr.core.data.repository.FavoritesRepository
import com.trackr.core.data.repository.RealtimeRepository
import com.trackr.core.model.FavoriteStationLine
import com.trackr.core.data.repository.SettingsRepository
import com.trackr.core.data.repository.UserLocationStore
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.CustomSourceMode
import com.trackr.core.model.TransitCity
import com.trackr.core.model.findSameCity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 写入数据源配置（Koin single，「数据源」页和「导入规则」页共用）。
 *
 * 换成了另一个数据源（另一份规则 / 另一个服务）时，各数据源的城市 id 写法不同，已选城市原样带过去会什么都查不到：
 * 按新城市表把它换成同一个城市，对不上就提示用户重选。等城市表要发请求，所以用自己的 [scope] 跑，
 * 用户保存完马上返回、页面的 ViewModel 没了也照样做完。
 *
 * @param realtime 换数据源后拉新城市表用；没有就不对（测试）
 * @param userLocationStore 用户还没选过城市时，按最近一次定位选城市（和首页自动切城市一致）
 */
class DataSourceSwitcher(
    private val settings: SettingsRepository,
    private val notices: MeNotices,
    private val realtime: RealtimeRepository? = null,
    private val favorites: FavoritesRepository? = null,
    private val userLocationStore: UserLocationStore? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {

    val customSource: StateFlow<CustomSourceConfig> get() = settings.customSource

    /** 当前配置（页面按它算出新配置再交回 [save]） */
    val current: CustomSourceConfig get() = settings.customSource.value

    fun save(config: CustomSourceConfig) {
        val before = settings.customSource.value
        settings.setCustomSource(config)
        val repo = realtime ?: return
        if (!config.isConfigured) return
        val sameSource = sourceIdentity(before) == sourceIdentity(config)
        scope.launch {
            val cities = repo.getSupportedCities(forceRefresh = true).getOrNull().orEmpty()
            if (cities.isEmpty()) return@launch
            if (!sameSource) {
                // 等城市表回来时用户又改了数据源：交给那一次去对
                if (sourceIdentity(settings.customSource.value) != sourceIdentity(config)) return@launch
            }
            val selected = settings.selectedCity.value
            // 还没选过城市（用的是默认城市）：首页只在这时按定位自动切城市，而 selectCity 会把它标成选过；
            // 所以先按定位找所在城市，找不到再按默认城市对，免得新用户导入规则后被钉在默认城市上
            val located = if (!settings.hasSavedCity.value) locatedCity(repo, cities) else null
            val matched = located ?: cities.findSameCity(selected) ?: selected
            if (!sameSource) {
                when {
                    cities.findSameCity(selected) == null -> notices.post("新数据源里没有「${selected.cityName}」，请在首页重新选择城市")
                    matched != selected -> settings.selectCity(matched)
                }
            }
            // 换数据源(或重新保存)后收藏里的 city/lineId 是旧源的写法，直接查会失败：按线路名在当前城市重搜一遍换成新源。
            remapFavorites(matched, repo)
        }
    }

    /** 收藏线路的 lineId 跨数据源不兼容：按线路名在新源搜索，命中就更新成新源的 lineId。只改成功匹配的，其余保留。 */
    private suspend fun remapFavorites(city: com.trackr.core.model.TransitCity, repo: RealtimeRepository) {
        val favRepo = favorites ?: return
        val current = favRepo.favorites.value
        if (current.isEmpty()) return
        for (fav in current) {
            runCatching {
                val result = repo.search(city, fav.lineName).getOrNull() ?: return@runCatching
                // 跨源线路名写法不同（掌上公交「28路」vs 车来了「28」）：去掉「路」字后再比，再退到 contains
                val favKey = fav.lineName.trim().removeSuffix("路")
                val favNoKey = fav.lineNo.trim().takeIf { it.isNotBlank() }?.removeSuffix("路")
                val summary = result.lines.firstOrNull {
                    val n = it.name.trim()
                    val no = it.lineNo.trim().takeIf { l -> l.isNotBlank() && !l.startsWith("r") }
                    n == favKey || n == fav.lineName ||
                        (favNoKey != null && (no == favNoKey || no == fav.lineNo)) ||
                        (n.length >= 2 && (favKey.contains(n) || n.contains(favKey)))
                } ?: return@runCatching
                val dir = summary.directions.firstOrNull { it.direction == fav.direction }
                    ?: summary.directions.firstOrNull()
                    ?: return@runCatching
                // 已经一致就不动
                if (dir.lineId == fav.lineId && dir.direction == fav.direction && fav.cityId == city.cityId) return@runCatching
                // id 保持不变（改 id 会让旧记录残留成两条收藏），只换数据源相关字段
                favRepo.updateFavorite(
                    fav.copy(
                        cityId = city.cityId,
                        cityName = city.cityName,
                        mygolbsCityCode = city.mygolbsCityCode.orEmpty(),
                        lineId = dir.lineId,
                        lineName = dir.name.ifBlank { fav.lineName },
                        lineNo = dir.lineNo.ifBlank { fav.lineNo },
                        direction = dir.direction,
                        source = dir.source
                    )
                )
            }
        }
    }

    fun close() {
        scope.cancel()
    }

    /** 最近一次定位所在的城市（新数据源城市表里的那一条）；没有定位或解析不出返回 null */
    private suspend fun locatedCity(repo: RealtimeRepository, cities: List<TransitCity>): TransitCity? {
        val (lat, lng) = userLocationStore?.userLocation?.value ?: return null
        val resolved = repo.resolveCityByLocation(lat, lng).getOrNull() ?: return null
        return cities.findSameCity(resolved)
    }

    /** 数据源的身份：模式 + 规则摘要或服务地址；只改令牌不算换数据源 */
    private fun sourceIdentity(config: CustomSourceConfig): String = when (config.mode) {
        CustomSourceMode.PROTOCOL_V1 -> "v1:${config.normalizedBaseUrl}"
        CustomSourceMode.LOCAL_RULE -> "rule:${config.ruleDigest}"
    }
}
