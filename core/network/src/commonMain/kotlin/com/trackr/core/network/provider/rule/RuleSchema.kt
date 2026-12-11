package com.trackr.core.network.provider.rule

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 本地声明式 JSON 规则数据源 Schema（v1，见 docs/rule-schema-v1.md）。
 *
 * 所有模型均位于 `:core:network` 的 `commonMain`，Android / iOS 共享同一套纯 Kotlin 解释器，
 * 不执行任何脚本代码。
 */
@Serializable
data class RuleDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val name: String = "",
    val description: String = "",
    val baseUrl: String = "",
    val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    val coordSystem: RuleCoordSystem = RuleCoordSystem(),
    val defaultHeaders: Map<String, String> = emptyMap(),
    /** 所有请求的公共部分，各端点的 `request` 只写和它不同的地方（合并规则见 [RequestDefaults]） */
    val defaultRequest: RequestDefaults? = null,
    val capabilities: RuleCapabilities? = null,
    val endpoints: RuleEndpoints
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MIN_TIMEOUT_MS = 3_000L
        const val DEFAULT_TIMEOUT_MS = 15_000L
        const val MAX_TIMEOUT_MS = 20_000L
    }
}

@Serializable(with = CoordSystemTypeSerializer::class)
enum class CoordSystemType {
    WGS84,
    GCJ02,
    BD09;

    companion object {
        fun parse(raw: String?): CoordSystemType? {
            val normalized = raw?.trim()?.uppercase()?.replace("-", "")?.replace("_", "") ?: return null
            return when (normalized) {
                "WGS84" -> WGS84
                "GCJ02" -> GCJ02
                "BD09" -> BD09
                else -> null
            }
        }
    }
}

internal object CoordSystemTypeSerializer : KSerializer<CoordSystemType> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.trackr.core.network.provider.rule.CoordSystemType", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: CoordSystemType) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): CoordSystemType {
        val raw = decoder.decodeString()
        return CoordSystemType.parse(raw)
            ?: throw IllegalArgumentException("不支持的坐标系：$raw（仅支持 WGS84 / GCJ02 / BD09）")
    }
}

@Serializable
data class RuleCoordSystem(
    val request: CoordSystemType = CoordSystemType.WGS84,
    val response: CoordSystemType = CoordSystemType.WGS84
)

@Serializable
data class RuleCapabilities(
    val nearby: Boolean? = null,
    val geocode: Boolean? = null,
    val timetable: Boolean? = null,
    val stopDetailIncludesBuses: Boolean? = null,
    val listAllLines: Boolean? = null
)

/** 结合端点配置与可选显式声明算出的有效能力集合 */
data class RuleEffectiveCapabilities(
    val nearby: Boolean,
    val geocode: Boolean,
    val timetable: Boolean,
    val stopDetailIncludesBuses: Boolean,
    val listAllLines: Boolean
)

@Serializable
data class RuleEndpoints(
    val cities: CitiesEndpoint,
    val search: SearchEndpoint,
    val line: LineEndpoint,
    val stop: StopEndpoint,
    val nearby: NearbyEndpoint? = null,
    val geocode: GeocodeEndpoint? = null,
    val timetable: TimetableEndpoint? = null,
    val lines: LinesEndpoint? = null
)

@Serializable
data class RuleRequest(
    /** `GET` / `POST`；不写时取 `defaultRequest.method`，再没有就是 `GET` */
    val method: String? = null,
    /** 不写时取 `defaultRequest.url` */
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    /**
     * 查询参数：名字 → 模板。渲染后由引擎做 URL 编码，拼到 [url] 后面（已有 `?` 时用 `&` 接上）。
     * 值里不要再写 `|url`。
     */
    val query: Map<String, String> = emptyMap(),
    /**
     * 表单体（仅 POST）：名字 → 模板，渲染后由引擎编码成 `a=1&b=2`，
     * 默认 `Content-Type: application/x-www-form-urlencoded`。不能和 [body] 同时写。
     */
    val form: Map<String, String> = emptyMap(),
    val body: String? = null,
    /** 不写时：有 [form] 用表单类型，否则 `application/json` */
    val contentType: String? = null,
    val successCheck: SuccessCheck? = null,
    /**
     * 本请求的计算变量：名字 → 模板，按书写顺序渲染，后面的可以引用前面的。
     * 用法如签名：`"vars": {"signSrc": "lineId={{lineId}}salt"}`，再在 URL 里写 `{{signSrc|md5}}`。
     */
    val vars: Map<String, String> = emptyMap(),
    /**
     * 响应预处理，按顺序执行：`extract` 在解析 JSON 之前处理原始文本，`decode` 在 [successCheck] 之后
     * 把某个字段解码 / 解密成新的响应根节点。所有 `extract` 必须写在 `decode` 前面。
     */
    val response: List<ResponseStep>? = null
)

/**
 * 顶层 `defaultRequest`：每个端点请求的公共部分。合并规则：
 * - `method`、`url`、`contentType`、`successCheck`：请求没写时用这里的；
 * - `headers`、`query`、`vars`：这里的在前，请求里同名的覆盖；
 * - `form`：只合进 POST 请求，且请求自己写了 `body` 时不合；
 * - `response`：请求没写（不是写了空数组）时用这里的，写 `[]` 表示这个请求不做预处理。
 */
@Serializable
data class RequestDefaults(
    val method: String? = null,
    val url: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val query: Map<String, String> = emptyMap(),
    val form: Map<String, String> = emptyMap(),
    val contentType: String? = null,
    val successCheck: SuccessCheck? = null,
    val vars: Map<String, String> = emptyMap(),
    val response: List<ResponseStep>? = null
)

internal const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded"

/** 把 [RequestDefaults] 合进一个请求，得到 method / contentType 都已确定的请求 */
internal fun RuleRequest.withDefaults(d: RequestDefaults?): RuleRequest {
    val effMethod = (method ?: d?.method ?: "GET").trim().uppercase()
    val effForm = if (d != null && effMethod == "POST" && body == null) d.form + form else form
    return copy(
        method = effMethod,
        url = url.ifBlank { d?.url.orEmpty() },
        headers = if (d == null) headers else d.headers + headers,
        query = if (d == null) query else d.query + query,
        form = effForm,
        contentType = contentType ?: d?.contentType ?: if (effForm.isNotEmpty()) FORM_CONTENT_TYPE else "application/json",
        successCheck = successCheck ?: d?.successCheck,
        vars = if (d == null) vars else d.vars + vars,
        response = response ?: d?.response ?: emptyList()
    )
}

/** 把顶层默认请求合进全部端点请求（导入校验前做，校验和运行时看到的都是合并后的请求） */
internal fun RuleDocument.withRequestDefaults(): RuleDocument {
    val d = defaultRequest
    fun RuleRequest.m() = withDefaults(d)
    val e = endpoints
    return copy(
        endpoints = e.copy(
            cities = e.cities.copy(request = e.cities.request?.m()),
            search = e.search.copy(
                request = e.search.request.m(),
                stopsRequest = e.search.stopsRequest?.let { it.copy(request = it.request.m()) }
            ),
            line = e.line.copy(
                request = e.line.request.m(),
                busesRequest = e.line.busesRequest?.let { it.copy(request = it.request.m()) }
            ),
            stop = e.stop.copy(request = e.stop.request.m()),
            nearby = e.nearby?.let { it.copy(request = it.request.m()) },
            geocode = e.geocode?.let { it.copy(request = it.request.m()) },
            timetable = e.timetable?.let { it.copy(request = it.request.m()) },
            lines = e.lines?.let { it.copy(request = it.request.m()) }
        )
    )
}

/** 一个响应预处理步骤，`extract` 和 `decode` 二选一 */
@Serializable
data class ResponseStep(
    val extract: ExtractStep? = null,
    val decode: DecodeStep? = null
)

/** 剥掉响应文本外层的前后缀：开始标记（after / afterLast）和结束标记（before / beforeLast）各最多一个 */
@Serializable
data class ExtractStep(
    val after: String? = null,
    val afterLast: String? = null,
    val before: String? = null,
    val beforeLast: String? = null
)

/**
 * 取 [path] 处的字符串，按 [steps] 依次变换，结果作为新的响应根节点。
 * 步骤：`"base64"`、`"hex"`、`"utf8"`、`"json"`（必须是最后一步）或
 * `{"aes": {"mode": "ECB|CBC", "key": "...", "keyEncoding": "utf8|hex|base64", "iv": "...", "ivEncoding": "..."}}`。
 */
@Serializable
data class DecodeStep(
    val path: String,
    val steps: List<JsonElement> = emptyList()
)

@Serializable
data class SuccessCheck(
    val path: String,
    val equals: String,
    val messagePath: String? = null
)

/**
 * 字段映射规则：JSON 中支持简写字符串 `"$.name"` 或完整对象 `{"path": ["$.a", "$.b"], ...}`。
 */
@Serializable(with = FieldRuleSerializer::class)
data class FieldRule(
    val paths: List<String> = emptyList(),
    val default: JsonPrimitive? = null,
    val scale: Double? = null,
    val offset: Double? = null,
    val split: String? = null,
    val index: Int? = null,
    val equals: String? = null,
    val trueValues: List<String> = emptyList(),
    val valueMap: Map<String, String> = emptyMap(),
    val template: String? = null,
    /**
     * 从取到的文字里只取第几个数字（从 0 数，负数从后数），如「2分钟/480米」取 0 得 `2`、取 1 得 `480`。
     * 在 path / template / split 之后、valueMap 之前做；文字里没有这么多数字时按没取到处理，走 default。
     */
    val numberAt: Int? = null
)

internal object FieldRuleSerializer : KSerializer<FieldRule> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor

    override fun deserialize(decoder: Decoder): FieldRule {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw IllegalStateException("FieldRuleSerializer 仅支持 JSON")
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> {
                if (!element.isString) throw IllegalArgumentException("字段映射简写必须是 JSONPath 字符串")
                FieldRule(paths = listOf(element.content))
            }
            is JsonObject -> {
                val paths = when (val p = element["path"]) {
                    null, is JsonNull -> emptyList()
                    is JsonPrimitive -> if (p.isString) listOf(p.content) else emptyList()
                    is JsonArray -> p.mapNotNull { (it as? JsonPrimitive)?.takeIf { prim -> prim.isString }?.content }
                    else -> throw IllegalArgumentException("FieldRule.path 必须是字符串或字符串数组")
                }
                val defaultPrim = (element["default"] as? JsonPrimitive)?.takeUnless { it is JsonNull }
                val scale = (element["scale"] as? JsonPrimitive)?.doubleOrNull
                val offset = (element["offset"] as? JsonPrimitive)?.doubleOrNull
                val split = (element["split"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val index = (element["index"] as? JsonPrimitive)?.intOrNull
                val equals = (element["equals"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
                val trueValues = (element["trueValues"] as? JsonArray)?.mapNotNull {
                    (it as? JsonPrimitive)?.takeUnless { prim -> prim is JsonNull }?.content
                }.orEmpty()
                val valueMap = (element["valueMap"] as? JsonObject)?.mapNotNull { (k, v) ->
                    val prim = (v as? JsonPrimitive)?.takeUnless { it is JsonNull } ?: return@mapNotNull null
                    k to prim.content
                }?.toMap().orEmpty()
                val template = (element["template"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val numberAt = (element["numberAt"] as? JsonPrimitive)?.intOrNull
                FieldRule(
                    paths = paths,
                    default = defaultPrim,
                    scale = scale,
                    offset = offset,
                    split = split,
                    index = index,
                    equals = equals,
                    trueValues = trueValues,
                    valueMap = valueMap,
                    template = template,
                    numberAt = numberAt
                )
            }
            else -> throw IllegalArgumentException("字段映射必须是字符串或对象")
        }
    }

    override fun serialize(encoder: Encoder, value: FieldRule) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw IllegalStateException("FieldRuleSerializer 仅支持 JSON")
        val isSimple = value.paths.size == 1 &&
            value.default == null &&
            value.scale == null &&
            value.offset == null &&
            value.split == null &&
            value.index == null &&
            value.equals == null &&
            value.trueValues.isEmpty() &&
            value.valueMap.isEmpty() &&
            value.template == null &&
            value.numberAt == null
        if (isSimple) {
            jsonEncoder.encodeJsonElement(JsonPrimitive(value.paths.first()))
            return
        }
        val obj = buildJsonObject {
            if (value.paths.size == 1) {
                put("path", value.paths.first())
            } else if (value.paths.size > 1) {
                put("path", JsonArray(value.paths.map(::JsonPrimitive)))
            }
            value.default?.let { put("default", it) }
            value.scale?.let { put("scale", it) }
            value.offset?.let { put("offset", it) }
            value.split?.let { put("split", it) }
            value.index?.let { put("index", it) }
            value.equals?.let { put("equals", it) }
            if (value.trueValues.isNotEmpty()) {
                put("trueValues", JsonArray(value.trueValues.map(::JsonPrimitive)))
            }
            if (value.valueMap.isNotEmpty()) {
                put("valueMap", JsonObject(value.valueMap.mapValues { JsonPrimitive(it.value) }))
            }
            value.template?.let { put("template", it) }
            value.numberAt?.let { put("numberAt", it) }
        }
        jsonEncoder.encodeJsonElement(obj)
    }
}

@Serializable
data class CitiesEndpoint(
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    val static: List<JsonElement> = emptyList(),
    val request: RuleRequest? = null,
    val itemsPath: String = "$[*]",
    val adcode: FieldRule? = null,
    val cityId: FieldRule? = null,
    val cityName: FieldRule? = null,
    val pinyin: FieldRule? = null,
    val province: FieldRule? = null,
    val parentCity: FieldRule? = null,
    val isHot: FieldRule? = null,
    val supportSubway: FieldRule? = null
)

@Serializable
data class DirectionMapping(
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    val lineId: FieldRule? = null,
    val name: FieldRule? = null,
    val lineNo: FieldRule? = null,
    val direction: FieldRule? = null,
    val startStop: FieldRule? = null,
    val endStop: FieldRule? = null,
    val firstTime: FieldRule? = null,
    val lastTime: FieldRule? = null,
    val price: FieldRule? = null
)

@Serializable
data class LinesListMapping(
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    /** `"flat"`（每项是一条方向，按线路名聚合）或 `"grouped"`（每项含 `directionsPath` 子数组） */
    val mode: String = "flat",
    val itemsPath: String,
    val directionsPath: String? = null,
    val name: FieldRule? = null,
    val lineNo: FieldRule? = null,
    val isSubway: FieldRule? = null,
    val lineId: FieldRule? = null,
    val direction: FieldRule? = null,
    val startStop: FieldRule? = null,
    val endStop: FieldRule? = null,
    val firstTime: FieldRule? = null,
    val lastTime: FieldRule? = null,
    val price: FieldRule? = null
)

@Serializable
data class SearchEndpoint(
    val request: RuleRequest,
    val lines: LinesListMapping,
    val stops: StopsListMapping? = null,
    /**
     * 搜站点要另发一个请求时写这里（线路和站点是两个接口）。和主请求并发，失败只影响站点结果；
     * 写了它就不能再写上面的 [stops]。
     */
    val stopsRequest: SearchStopsRequest? = null,
    /**
     * 接口不按关键字搜索（只能拉全量列表）时，在本地按关键字过滤：列出要匹配的字段，
     * 可选 `name`、`lineNo`、`startStop`、`endStop`。不区分大小写的包含匹配；站点按名称过滤。留空不过滤。
     */
    val keywordFilter: List<String> = emptyList()
) {
    companion object {
        val KEYWORD_FILTER_FIELDS = setOf("name", "lineNo", "startStop", "endStop")
    }
}

/** `search.stopsRequest`：搜站点的第二个请求，变量和主请求相同（`keyword`、`userLat` / `userLng`、`city.*`） */
@Serializable
data class SearchStopsRequest(
    val request: RuleRequest,
    val stops: StopsListMapping
)

@Serializable
data class LinesEndpoint(
    val request: RuleRequest,
    val lines: LinesListMapping
)

@Serializable
data class BusStopMapping(
    /** 按字段关联同一响应里的另一个数组，匹配上的元素里算出的值当作本层 vars 用（见 docs/rule-schema-v1.md 3.2） */
    val join: List<JoinRule> = emptyList(),
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    val itemsPath: String,
    val stopId: FieldRule? = null,
    val name: FieldRule,
    val order: FieldRule? = null,
    val lat: FieldRule? = null,
    val lng: FieldRule? = null,
    val physicalStId: FieldRule? = null,
    val namesakeStId: FieldRule? = null,
    val statusNote: FieldRule? = null
)

@Serializable
data class LiveBusMapping(
    /** 按字段关联同一响应里的另一个数组，匹配上的元素里算出的值当作本层 vars 用（见 docs/rule-schema-v1.md 3.2） */
    val join: List<JoinRule> = emptyList(),
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    val itemsPath: String,
    val busId: FieldRule? = null,
    val plateOrFleetNo: FieldRule? = null,
    val order: FieldRule? = null,
    /** 当接口用站点 ID 标识车辆位置时，配合 `orderResolve = "byStopId"` 反查 1-based 站序 */
    val currentStopId: FieldRule? = null,
    val isArrived: FieldRule? = null,
    val segmentProgress: FieldRule? = null,
    val lat: FieldRule? = null,
    val lng: FieldRule? = null,
    val etaSeconds: FieldRule? = null,
    /** 接口给的是"到达的绝对毫秒时间戳"时写这里，引擎用当前时间算出 etaSeconds */
    val etaMillis: FieldRule? = null,
    val distanceToTargetMeters: FieldRule? = null,
    val expectedArrivalTimeText: FieldRule? = null,
    val capacityLevel: FieldRule? = null,
    val nextStopName: FieldRule? = null,
    /**
     * 只用于站点的 `approachingBuses`：站序取不到（≤0）但有 ETA 或已到站的车也保留，`order` 记 0，
     * 页面只按时间显示。这种车没法拿来追踪，所以写了它 `capabilities.stopDetailIncludesBuses` 不能是 true
     * （「一起等」会改查线路详情）。默认 false：没有站序的车丢掉。
     */
    val keepWithoutOrder: Boolean = false
)

/**
 * 关联另一个数组：在响应根的 [itemsPath] 上按 [key] 建索引，当前元素按 [on] 算出的值去找，
 * 找到的那一项上按 [vars] 算出命名值，给当前元素的模板用。键比较前去掉首尾空白；同键多项取第一项。
 *
 * ```json
 * "join": [{
 *   "itemsPath": "$.etaList[*]", "key": "$.plate", "on": "$.busNo",
 *   "vars": { "etaMin": "$.minutes" }
 * }],
 * "etaSeconds": { "template": "{{etaMin}}", "scale": 60 }
 * ```
 */
@Serializable
data class JoinRule(
    val itemsPath: String,
    val key: FieldRule,
    val on: FieldRule,
    val vars: Map<String, FieldRule> = emptyMap()
)

@Serializable
data class LineBusesRequest(
    val request: RuleRequest,
    /** `"direct"`（直接读 order）| `"byStopId"`（按 currentStopId 匹配站表）| `"byCoord"`（按经纬度投影到站表） */
    val orderResolve: String = "direct",
    val buses: LiveBusMapping,
    /** 在车辆请求响应根上算出的命名中间值，给下面两个字段的模板用 */
    val vars: Map<String, FieldRule> = emptyMap(),
    /** 写了就从车辆请求的响应里读运营状态，覆盖主请求读到的 */
    val operatingState: FieldRule? = null,
    /** 写了就从车辆请求的响应里读状态说明，覆盖主请求读到的 */
    val statusDescription: FieldRule? = null
)

@Serializable
data class LineEndpoint(
    val request: RuleRequest,
    /** 从主请求响应提取给 `busesRequest` 使用的变量，模板中通过 `{{detail.<key>}}` 引用 */
    val extractVars: Map<String, String> = emptyMap(),
    /** 在主请求响应根上算出的命名中间值，给 `line` / `reverseDirection` / `operatingState` 等根级字段的模板用 */
    val vars: Map<String, FieldRule> = emptyMap(),
    val line: DirectionMapping? = null,
    val reverseDirection: DirectionMapping? = null,
    val operatingState: FieldRule? = null,
    val statusDescription: FieldRule? = null,
    val nextDepartureFromStart: FieldRule? = null,
    val targetOrder: FieldRule? = null,
    val stops: BusStopMapping,
    val buses: LiveBusMapping? = null,
    val busesOrderResolve: String = "direct",
    val busesRequest: LineBusesRequest? = null
)

@Serializable
data class StopLineMapping(
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    val itemsPath: String,
    val line: DirectionMapping,
    val targetOrder: FieldRule? = null,
    val targetStopId: FieldRule? = null,
    val targetStopName: FieldRule? = null,
    val statusText: FieldRule? = null,
    val preArrivalTime: FieldRule? = null,
    val approachingBuses: LiveBusMapping? = null
)

@Serializable
data class StopsListMapping(
    /** 按字段关联同一响应里的另一个数组，匹配上的元素里算出的值当作本层 vars 用（见 docs/rule-schema-v1.md 3.2） */
    val join: List<JoinRule> = emptyList(),
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    val itemsPath: String,
    val stopId: FieldRule? = null,
    val name: FieldRule,
    val distanceMeters: FieldRule? = null,
    val lat: FieldRule? = null,
    val lng: FieldRule? = null,
    val physicalStId: FieldRule? = null,
    val namesakeStId: FieldRule? = null,
    val isSubway: FieldRule? = null,
    val lines: StopLineMapping? = null
)

@Serializable
data class StopEndpoint(
    val request: RuleRequest,
    val stops: StopsListMapping
)

@Serializable
data class NearbyEndpoint(
    val request: RuleRequest,
    val stops: StopsListMapping,
    /**
     * 附近站接口只给站、不给经停线路时写 `true`：对返回的每个站（最多 `limit` 个、并发 ≤3）
     * 再调一次 `stop` 端点，拿它的经停线路补上；某个站补查失败就保持没有线路。
     * 已经映射出线路的站不再补查。
     */
    val fillLinesFromStop: Boolean = false
)

@Serializable
data class GeocodeEndpoint(
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    val request: RuleRequest,
    val city: FieldRule? = null,
    val district: FieldRule? = null
)

@Serializable
data class TimetableSegmentMapping(
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    val itemsPath: String,
    val fromTime: FieldRule? = null,
    val toTime: FieldRule? = null,
    val intervalMinutes: FieldRule? = null,
    val intervalTips: FieldRule? = null,
    val departuresPath: String? = null,
    /** 时段标签（如「早高峰」），显示在发车间隔前面 */
    val peakLabel: FieldRule? = null
)

@Serializable
data class TimetableEndpoint(
    /** 本层的命名中间值：先按字段规则算出来，再给本层和下层的 `template` 用（见 docs/rule-schema-v1.md 3.2） */
    val vars: Map<String, FieldRule> = emptyMap(),
    val request: RuleRequest,
    val nextDeparture: FieldRule? = null,
    val nextDepartureSource: FieldRule? = null,
    val todayDeparturesPath: String? = null,
    val yesterdayDeparturesPath: String? = null,
    val depDesc: FieldRule? = null,
    val segments: TimetableSegmentMapping? = null
)
