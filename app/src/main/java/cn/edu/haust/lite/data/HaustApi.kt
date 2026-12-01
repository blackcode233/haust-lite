package cn.edu.haust.lite.data

import android.util.Log
import cn.edu.haust.lite.model.CampusCardSummary
import cn.edu.haust.lite.model.MessageItem
import cn.edu.haust.lite.model.NewsItem
import cn.edu.haust.lite.model.ScheduleEvent
import cn.edu.haust.lite.model.ServiceItem
import cn.edu.haust.lite.model.TaskItem
import cn.edu.haust.lite.model.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Direct client for Henan University of Science and Technology (HAUST) official microservices.
 * All authenticated endpoints share the `X-Id-Token` JWT header.
 */
object HaustApi {
    const val CAS_URL = "https://cas.haust.edu.cn/cas/"
    const val CAS_TOKEN_URL = "https://cas.haust.edu.cn/token/"
    const val PORTAL_API = "https://i.haust.edu.cn/portal-api"
    const val PERSONAL_API = "https://authx-service.haust.edu.cn/personal"
    const val MESSAGE_API = "https://message-service.haust.edu.cn/center"
    const val TASK_API = "https://transaction.haust.edu.cn/ttc"
    const val SUPERAPP_H5 = "https://isuperapp.haust.edu.cn/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun JSONObject.optStr(key: String, fallback: String = ""): String {
        if (isNull(key)) return fallback
        val v = optString(key, "").trim()
        return if (v.isEmpty() || v.equals("null", ignoreCase = true)) fallback else v
    }

    private fun appendQueryParam(url: String, key: String, value: String): String {
        val hashIdx = url.indexOf('#')
        val quesIdx = url.indexOf('?')
        val encodedVal = URLEncoder.encode(value, "UTF-8")
        return if (hashIdx != -1 && (quesIdx == -1 || quesIdx < hashIdx)) {
            val beforeHash = url.substring(0, hashIdx)
            val hashPart = url.substring(hashIdx)
            val sep = if (beforeHash.contains('?')) "&" else "?"
            "$beforeHash$sep$key=$encodedVal$hashPart"
        } else {
            val sep = if (quesIdx != -1) "&" else "?"
            "$url$sep$key=$encodedVal"
        }
    }

    data class PreparedServiceRequest(
        val url: String,
        val headers: Map<String, String>,
        val cookies: Map<String, String>
    )

    /**
     * Exact port of HAUST SuperApp's `addParamByTokenAccept` + native WebView `cookie`/`header` injection.
     */
    fun prepareServiceRequest(
        targetUrl: String,
        idToken: String,
        tokenAccept: String = ""
    ): PreparedServiceRequest {
        if (targetUrl.isBlank()) {
            return PreparedServiceRequest(SUPERAPP_H5, emptyMap(), emptyMap())
        }
        if (idToken.isBlank()) {
            return PreparedServiceRequest(targetUrl.trim(), emptyMap(), emptyMap())
        }
        var url = targetUrl.trim()
        val headers = linkedMapOf("X-Id-Token" to idToken)
        val cookies = linkedMapOf(
            "idToken" to idToken,
            "userToken" to idToken
        )
        var handled = false

        if (tokenAccept.isNotBlank()) {
            val arr = runCatching { JSONArray(tokenAccept) }.getOrNull()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val tokenType = item.optStr("tokenType").lowercase(Locale.ROOT)
                    val tokenKey = item.optStr("tokenKey")
                    if (tokenType.isBlank() || tokenKey.isBlank()) continue
                    when (tokenType) {
                        "cas" -> if (!url.startsWith(tokenKey)) {
                            val encoded = URLEncoder.encode(url, "UTF-8")
                            url = "$tokenKey?service=$encoded&idToken=$idToken"
                            handled = true
                        }
                        "url" -> {
                            url = appendQueryParam(url, tokenKey, idToken)
                            handled = true
                        }
                        "cookie" -> {
                            cookies[tokenKey] = idToken
                            handled = true
                        }
                        "header" -> {
                            headers[tokenKey] = idToken
                            handled = true
                        }
                    }
                }
            }
        }

        if (!handled && url.startsWith(CAS_URL) && !url.contains("idToken=")) {
            url = appendQueryParam(url, "idToken", idToken)
        }
        return PreparedServiceRequest(url, headers, cookies)
    }

    /**
     * Direct password login via Supwisdom Token API (`cas.haust.edu.cn/token/password/passwordLogin`).
     * Returns Result<String> containing the JWT idToken on success.
     */
    suspend fun loginWithPassword(username: String, password: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val form = FormBody.Builder()
                    .add("username", username.trim())
                    .add("password", password)
                    .add("appId", "cn.edu.haust.lite")
                    .add("deviceId", "android-lite")
                    .add("osType", "android")
                    .build()
                val req = Request.Builder()
                    .url("${CAS_TOKEN_URL}password/passwordLogin")
                    .post(form)
                    .header("Accept", "application/json")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    val data = json?.optJSONObject("data")
                    val token = data?.optString("idToken")
                        ?.ifBlank { json.optString("idToken") }
                        .orEmpty()
                    if (resp.isSuccessful && token.isNotBlank()) {
                        Result.success(token)
                    } else {
                        val msg = json?.optString("message")
                            ?.ifBlank { json.optString("msg") }
                            ?: "登录失败 (HTTP ${resp.code})，可尝试使用「CAS 网页登录」"
                        Result.failure(IllegalStateException(msg))
                    }
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException("网络连接失败：${e.localizedMessage ?: "请检查网络或切换 CAS 网页登录"}"))
            }
        }

    // Stores last HTTP status & response snippet per endpoint for in-app diagnostics.
    val lastDiagnostics = linkedMapOf<String, String>()

    private fun recordDiag(key: String, status: String) {
        synchronized(lastDiagnostics) {
            lastDiagnostics[key] = status
        }
    }

    private fun Request.Builder.addHaustHeaders(token: String): Request.Builder = this
        .header("X-Id-Token", token)
        .header("X-Terminal-Info", "app")
        .header("X-Device-Info", "Android")
        .header("X-Device-Infos", """{"packagename":"__UNI__AA068AD","version":"1.0.0","system":"Android"}""")
        .header("Accept", "application/json")

    private suspend fun getJson(url: String, token: String, diagKey: String? = null): JSONObject? =
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .addHaustHeaders(token)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    diagKey?.let { recordDiag(it, "GET HTTP ${resp.code} | ${raw.take(220)}") }
                    if (!resp.isSuccessful || raw.isBlank()) return@withContext null
                    runCatching { JSONObject(raw) }.getOrNull()
                }
            } catch (e: Exception) {
                diagKey?.let { recordDiag(it, "GET ERR: ${e.message}") }
                null
            }
        }

    private suspend fun postJson(url: String, token: String, payload: JSONObject, diagKey: String? = null): JSONObject? =
        withContext(Dispatchers.IO) {
            try {
                val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url(url)
                    .post(body)
                    .addHaustHeaders(token)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    diagKey?.let { recordDiag(it, "POST HTTP ${resp.code} | ${raw.take(220)}") }
                    if (!resp.isSuccessful || raw.isBlank()) return@withContext null
                    runCatching { JSONObject(raw) }.getOrNull()
                }
            } catch (e: Exception) {
                diagKey?.let { recordDiag(it, "POST ERR: ${e.message}") }
                null
            }
        }

    suspend fun fetchUserProfile(token: String): UserProfile? {
        val root = getJson("$PERSONAL_API/api/v1/personal/me/user", token) ?: return null
        val d = root.optJSONObject("data") ?: root
        return UserProfile(
            accountName = d.optString("accountName", d.optString("username", "")),
            userName = d.optString("userName", d.optString("name", "")),
            department = d.optString("organizationName", d.optString("deptName", "")),
            identityType = d.optString("identityTypeName", ""),
            mobile = d.optString("mobile", ""),
            email = d.optString("email", "")
        )
    }

    suspend fun fetchCampusSummary(token: String): CampusCardSummary {
        val ecardJson = getJson("$PORTAL_API/v2/personalData/getMyECard", token)
        val bookJson = getJson("$PORTAL_API/v2/personalData/getMyBooks", token)
        val mailJson = getJson("$PORTAL_API/v2/personalData/getMailbox", token)
        val weatherJson = getJson("$PORTAL_API/v1/weather/getWeather", token)

        val ecardVal = ecardJson?.optJSONObject("data")?.let { d ->
            d.optString("balance").ifBlank { d.optString("cardBalance", "--") }
        } ?: "--"

        val bookVal = bookJson?.optJSONObject("data")?.let { d ->
            d.optString("borrowCount").ifBlank { d.optString("count", "--") }
        } ?: "--"

        val mailVal = mailJson?.optJSONObject("data")?.let { d ->
            d.optString("unreadCount").ifBlank { d.optString("unReadNum", "--") }
        } ?: "--"

        val wData = weatherJson?.optJSONObject("data")
        val weatherText = wData?.optString("weather", wData.optString("text", "")) ?: ""
        val temp = wData?.optString("temperature", wData.optString("temp", "")) ?: ""

        return CampusCardSummary(
            ecardBalance = ecardVal,
            bookCount = bookVal,
            unreadMailCount = mailVal,
            weatherText = weatherText,
            temperature = temp
        )
    }

    suspend fun fetchAllServices(token: String): List<ServiceItem> {
        val collectedIds = fetchCollectedServiceIds(token)
        // 1) Official primary endpoint: POST /v1/service/list with JSON "{}"
        val root = postJson("$PORTAL_API/v1/service/list", token, JSONObject(), "services_list")
            // 2) Official fallback: POST /v2/service/serviceShowAll with query params & JSON "{}"
            ?: postJson(
                "$PORTAL_API/v2/service/serviceShowAll?keyWord=&showType=ALL&returnType=label&showPublic=true&my=false&serviceType=1,2,3,4,5",
                token,
                JSONObject(),
                "services_showAll"
            )
            ?: return emptyList()

        val result = mutableListOf<ServiceItem>()
        val seenIds = mutableSetOf<String>()

        fun addIfNew(item: ServiceItem) {
            val key = item.id.ifBlank { "${item.name}|${item.url}" }
            if (seenIds.add(key)) result.add(item)
        }

        val dataAny = root.opt("data")
        val groups: JSONArray? = when (dataAny) {
            is JSONArray -> dataAny
            is JSONObject -> dataAny.optJSONArray("list")
                ?: dataAny.optJSONArray("records")
                ?: dataAny.optJSONArray("services")
            else -> null
        }

        if (groups != null) {
            for (i in 0 until groups.length()) {
                val obj = groups.optJSONObject(i) ?: continue
                val children = obj.optJSONArray("services")
                    ?: obj.optJSONArray("serviceList")
                    ?: obj.optJSONArray("children")
                if (children != null) {
                    val cat = obj.optStr("label")
                        .ifBlank { obj.optStr("name") }
                        .ifBlank { obj.optStr("labelName") }
                        .ifBlank { obj.optStr("tagName") }
                        .ifBlank { obj.optStr("title", "校园服务") }
                    for (j in 0 until children.length()) {
                        children.optJSONObject(j)?.let { s ->
                            addIfNew(parseService(s, cat, collectedIds))
                        }
                    }
                } else {
                    val cat = obj.optStr("categoryName")
                        .ifBlank { obj.optStr("label") }
                        .ifBlank { obj.optStr("tagName", "校园服务") }
                    addIfNew(parseService(obj, cat, collectedIds))
                }
            }
        }
        return result
    }

    private suspend fun fetchCollectedServiceIds(token: String): Set<String> {
        val root = getJson("$PORTAL_API/v1/service/collect/list", token) ?: return emptySet()
        val arr = root.optJSONArray("data") ?: return emptySet()
        val set = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").ifBlank { o.optString("serviceId") }
            if (id.isNotBlank()) set.add(id)
        }
        return set
    }

    suspend fun toggleCollectService(token: String, serviceId: String, collect: Boolean): Boolean {
        val type = if (collect) 1 else 0
        val res = getJson("$PORTAL_API/v1/service/collectCancelService?serviceId=$serviceId&type=$type", token)
        return res != null
    }

    private fun parseService(obj: JSONObject, defaultCat: String, collectedIds: Set<String>): ServiceItem {
        val id = obj.optStr("id").ifBlank { obj.optStr("serviceId") }
        val name = obj.optStr("serviceName")
            .ifBlank { obj.optStr("name") }
            .ifBlank { obj.optStr("title", "未命名服务") }
        val url = obj.optStr("serviceUrl")
            .ifBlank { obj.optStr("mobileUrl") }
            .ifBlank { obj.optStr("h5Url") }
            .ifBlank { obj.optStr("url") }
        val desc = obj.optStr("desc")
            .ifBlank { obj.optStr("serviceDesc") }
            .ifBlank { obj.optStr("description") }
            .ifBlank { obj.optStr("summary") }
        val cat = obj.optStr("categoryName")
            .ifBlank { obj.optStr("tagName", defaultCat) }
        val tokenAccept = obj.optStr("tokenAccept")
        if (name.contains("课表") || name.contains("充值") || name.contains("成绩")) {
            Log.d("HaustApi", "Service[$name] raw=${obj.toString().take(500)}")
        }
        return ServiceItem(
            id = id,
            name = name,
            category = cat,
            url = url,
            description = desc,
            isCollected = id in collectedIds || obj.optBoolean("isCollect", false),
            tokenAccept = tokenAccept
        )
    }

    suspend fun fetchNews(token: String): List<NewsItem> {
        val list = mutableListOf<NewsItem>()
        val seenIds = mutableSetOf<String>()

        // 1) Official flow: GET /v1/cms/Column/getColumnList -> GET /v3/cms/content/getColumncontents
        val colRoot = getJson("$PORTAL_API/v1/cms/Column/getColumnList", token, "news_columns")
        val columns = colRoot?.optJSONArray("data")
            ?: colRoot?.optJSONObject("data")?.optJSONArray("records")
        if (columns != null && columns.length() > 0) {
            val maxCols = minOf(columns.length(), 4)
            for (c in 0 until maxCols) {
                val col = columns.optJSONObject(c) ?: continue
                val colId = col.optString("id").ifBlank { col.optString("columnId") }
                val colName = col.optString("name").ifBlank { col.optString("columnName", "校园公告") }
                if (colId.isBlank()) continue

                val url = "$PORTAL_API/v3/cms/content/getColumncontents" +
                    "?columnId=$colId&pageNo=1&pageSize=8&loadContent=false&loadPicContents=false"
                val contentRoot = getJson(url, token) ?: continue
                val dataObj = contentRoot.optJSONObject("data")
                val arr = dataObj?.optJSONArray("allContents")
                    ?: dataObj?.optJSONArray("records")
                    ?: dataObj?.optJSONArray("contents")
                    ?: contentRoot.optJSONArray("data")
                    ?: continue
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "${colId}_$i")
                    if (!seenIds.add(id)) continue
                    list.add(parseNewsItem(o, colName, id))
                }
            }
        }

        // 2) Fallback: hot CMS news if column list was empty
        if (list.isEmpty()) {
            val hotRoot = getJson("$PORTAL_API/v1/cms/content/getHotCms", token)
            val arr = hotRoot?.optJSONObject("data")?.optJSONArray("allContents")
                ?: hotRoot?.optJSONObject("data")?.optJSONArray("records")
                ?: hotRoot?.optJSONArray("data")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "hot_$i")
                    if (seenIds.add(id)) list.add(parseNewsItem(o, "校园资讯", id))
                }
            }
        }
        return list
    }

    private fun parseNewsItem(o: JSONObject, defaultCol: String, id: String): NewsItem {
        val rawUrl = o.optStr("url")
            .ifBlank { o.optStr("contentUrl") }
            .ifBlank { o.optStr("linkUrl") }
            .ifBlank { o.optStr("detailUrl") }
        return NewsItem(
            id = id,
            title = o.optStr("title", "校园资讯"),
            columnName = o.optStr("columnName").ifBlank { defaultCol },
            publishTime = o.optStr("publishTime")
                .ifBlank { o.optStr("releaseTime") }
                .ifBlank { o.optStr("createTime") }
                .take(16),
            summary = o.optStr("summary")
                .ifBlank { o.optStr("description") }
                .ifBlank { o.optStr("subTitle") },
            contentHtml = o.optStr("content"),
            url = rawUrl
        )
    }

    suspend fun fetchCurrentWeek(token: String): Int {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Calendar.getInstance(Locale.CHINA).time)
        val rand = (100..999).random()
        val root = getJson(
            "$PORTAL_API/v1/calendar/share/schedule/getWeekOfTeaching?today=$today&random_number=$rand",
            token,
            "week_of_teaching"
        ) ?: return 1
        var d = root.optJSONObject("data")
        if (d?.optJSONObject("data") != null) d = d.optJSONObject("data")
        if (d != null) {
            val dateArr = d.optJSONArray("date")
            if (dateArr != null && dateArr.length() > 0) {
                val rawFirst = dateArr.optString(0, "").trim()
                val wk = rawFirst.substringBefore(",").trim().toIntOrNull()
                    ?: dateArr.optInt(0, -1)
                if (wk in 1..24) return wk
            }
            val w = d.optInt("week", -1).takeIf { it > 0 }
                ?: d.optInt("teachingWeek", -1).takeIf { it > 0 }
                ?: d.optInt("currentWeek", -1).takeIf { it > 0 }
                ?: d.optInt("weekNo", 1)
            return w.coerceIn(1, 24)
        }
        return root.optInt("data", 1).coerceIn(1, 24)
    }

    /**
     * Fetches weekly schedule using HAUST's real date-range contract:
     * GET /v1/calendar/share/schedule/getEvents?startDate=YYYY-MM-DD&endDate=YYYY-MM-DD
     * Response: { data: { schedule: { "YYYY-MM-DD": { calendarList: [...] } } } }
     */
    suspend fun fetchScheduleEvents(token: String, weekOffsetFromCurrent: Int = 0): List<ScheduleEvent> {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        val cal = Calendar.getInstance(Locale.CHINA).apply {
            firstDayOfWeek = Calendar.MONDAY
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            add(Calendar.WEEK_OF_YEAR, weekOffsetFromCurrent)
        }
        val startDate = sdf.format(cal.time)
        cal.add(Calendar.DAY_OF_YEAR, 6)
        val endDate = sdf.format(cal.time)

        val root = getJson(
            "$PORTAL_API/v1/calendar/share/schedule/getEvents?startDate=$startDate&endDate=$endDate",
            token,
            "schedule_events"
        ) ?: return emptyList()

        val events = mutableListOf<ScheduleEvent>()
        val dataObj = root.optJSONObject("data")
        val scheduleMap = dataObj?.optJSONObject("schedule")

        if (scheduleMap != null) {
            val keys = scheduleMap.keys()
            while (keys.hasNext()) {
                val dateKey = keys.next()
                val dayOfWeek = parseDayOfWeek(dateKey, sdf)
                val dayObj = scheduleMap.optJSONObject(dateKey) ?: continue
                val list = dayObj.optJSONArray("calendarList") ?: continue
                for (i in 0 until list.length()) {
                    val o = list.optJSONObject(i) ?: continue
                    events.add(parseScheduleEvent(o, dayOfWeek, "${dateKey}_$i"))
                }
            }
        } else {
            val arr = root.optJSONArray("data") ?: dataObj?.optJSONArray("calendarList")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val day = o.optInt("dayOfWeek", o.optInt("weekDay", 1)).coerceIn(1, 7)
                    events.add(parseScheduleEvent(o, day, "$i"))
                }
            }
        }
        return events.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }, { it.startTime }))
    }

    private fun parseDayOfWeek(dateStr: String, sdf: SimpleDateFormat): Int {
        return try {
            val d = sdf.parse(dateStr.take(10)) ?: return 1
            val c = Calendar.getInstance(Locale.CHINA).apply { time = d }
            when (c.get(Calendar.DAY_OF_WEEK)) {
                Calendar.MONDAY -> 1
                Calendar.TUESDAY -> 2
                Calendar.WEDNESDAY -> 3
                Calendar.THURSDAY -> 4
                Calendar.FRIDAY -> 5
                Calendar.SATURDAY -> 6
                Calendar.SUNDAY -> 7
                else -> 1
            }
        } catch (_: Exception) {
            1
        }
    }

    private fun inferSectionFromTime(startTime: String): Int {
        val hour = startTime.take(2).toIntOrNull() ?: return 1
        return when {
            hour < 10 -> 1
            hour < 12 -> 3
            hour < 16 -> 5
            hour < 18 -> 7
            else -> 9
        }
    }

    private fun parseScheduleEvent(o: JSONObject, dayOfWeek: Int, fallbackId: String): ScheduleEvent {
        val startTime = o.optString("startTime")
            .ifBlank { o.optString("startDate").substringAfter(" ", "") }
            .take(5)
        val endTime = o.optString("endTime")
            .ifBlank { o.optString("endDate").substringAfter(" ", "") }
            .take(5)
        val rawStartSec = o.optInt("startSection", o.optInt("beginSection", -1))
        val startSec = if (rawStartSec in 1..12) rawStartSec else inferSectionFromTime(startTime)
        val rawEndSec = o.optInt("endSection", -1)
        val endSec = if (rawEndSec in startSec..12) rawEndSec else (startSec + 1).coerceAtMost(12)

        val title = o.optString("scheduleTitle")
            .ifBlank { o.optString("title") }
            .ifBlank { o.optString("name") }
            .ifBlank { o.optString("courseName") }
            .ifBlank { o.optString("summary", "日程") }
        val location = o.optString("address")
            .ifBlank { o.optString("location") }
            .ifBlank { o.optString("place", "") }
        val teacher = o.optString("teacher")
            .ifBlank { o.optString("teacherName") }
            .ifBlank { o.optString("calendarName", "") }

        return ScheduleEvent(
            id = o.optString("id").ifBlank { fallbackId },
            title = title,
            location = location,
            teacher = teacher,
            dayOfWeek = dayOfWeek,
            startSection = startSec,
            endSection = endSec,
            startTime = startTime,
            endTime = endTime,
            isPersonal = o.optBoolean("isPersonal", false)
        )
    }

    suspend fun savePersonalSchedule(token: String, title: String, location: String, dayOfWeek: Int, startSection: Int): Boolean {
        val payload = JSONObject()
            .put("title", title)
            .put("address", location)
            .put("dayOfWeek", dayOfWeek)
            .put("startSection", startSection)
            .put("endSection", (startSection + 1).coerceAtMost(12))
        return postJson("$PORTAL_API/v1/calendar/share/schedule/save", token, payload) != null
    }

    suspend fun fetchMessages(token: String): List<MessageItem> {
        val root = getJson("$MESSAGE_API/api/v1/messageCenter/listMessageRecord?pageNo=1&pageSize=20", token)
            ?: return emptyList()
        val arr = root.optJSONObject("data")?.optJSONArray("records")
            ?: root.optJSONObject("data")?.optJSONArray("list")
            ?: root.optJSONArray("data")
            ?: return emptyList()
        val list = mutableListOf<MessageItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                MessageItem(
                    id = o.optString("id", "$i"),
                    title = o.optString("title", o.optString("subject", "系统通知")),
                    content = o.optString("content", o.optString("summary", "")),
                    sender = o.optString("appName", o.optString("senderName", "校园通知")),
                    sendTime = o.optString("sendTime", o.optString("createTime", "")),
                    isRead = o.optInt("readStatus", 0) == 1 || o.optBoolean("isRead", false),
                    detailUrl = o.optString("url", "")
                )
            )
        }
        return list
    }

    suspend fun markAllMessagesRead(token: String): Boolean {
        return getJson("$MESSAGE_API/api/v1/messageCenter/messageRecordReadedByAccountName", token) != null
    }

    suspend fun fetchTasks(token: String, category: String): List<TaskItem> {
        val (primaryPath, fallbackPath) = when (category) {
            "done" -> "/api/ttc/center-list/getHandleList?pageNo=1&pageSize=20" to "/v1/transaction/myHandle?pageNo=1&pageSize=20"
            "apply" -> "/api/ttc/center-list/getInitiateList?pageNo=1&pageSize=20&status=progress" to "/v1/transaction/myApplyAll?pageNo=1&pageSize=20"
            else -> "/api/ttc/center-list/getToDoList?pageNo=1&pageSize=20" to "/v1/transaction/myTodo?pageNo=1&pageSize=20"
        }
        val root = getJson("$TASK_API$primaryPath", token, "tasks_$category")
            ?: getJson("$TASK_API$fallbackPath", token, "tasks_${category}_fb")
            ?: return emptyList()
        val arr = root.optJSONObject("data")?.optJSONArray("items")
            ?: root.optJSONObject("data")?.optJSONArray("records")
            ?: root.optJSONObject("data")?.optJSONArray("list")
            ?: root.optJSONArray("data")
            ?: return emptyList()
        val list = mutableListOf<TaskItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                TaskItem(
                    id = o.optString("id", "$i"),
                    title = o.optString("title", o.optString("processName", "校园事务")),
                    status = o.optString("statusName", if (category == "todo") "待处理" else "已办结"),
                    category = category,
                    updateTime = o.optString("updateTime", o.optString("createTime", "")),
                    url = o.optString("url", o.optString("mobileUrl", ""))
                )
            )
        }
        return list
    }
}
