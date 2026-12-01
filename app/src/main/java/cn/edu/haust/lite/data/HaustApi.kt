package cn.edu.haust.lite.data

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

    /**
     * Builds the official CAS SSO link used by HAUST SuperApp when opening any campus H5 service.
     */
    fun buildCasSsoUrl(targetUrl: String, idToken: String): String {
        if (targetUrl.isBlank()) return SUPERAPP_H5
        if (idToken.isBlank()) return targetUrl
        if (targetUrl.startsWith(CAS_URL)) {
            return if (targetUrl.contains("idToken=")) targetUrl else "$targetUrl&idToken=$idToken"
        }
        val encoded = URLEncoder.encode(targetUrl, "UTF-8")
        return "${CAS_URL}login?service=$encoded&idToken=$idToken"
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

    private suspend fun getJson(url: String, token: String): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("X-Id-Token", token)
                .header("Accept", "application/json")
                .header("X-Terminal-Info", "android")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) null else JSONObject(raw)
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun postJson(url: String, token: String, payload: JSONObject): JSONObject? =
        withContext(Dispatchers.IO) {
            try {
                val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url(url)
                    .post(body)
                    .header("X-Id-Token", token)
                    .header("Accept", "application/json")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val raw = resp.body?.string().orEmpty()
                    if (raw.isBlank()) null else JSONObject(raw)
                }
            } catch (_: Exception) {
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
        val root = getJson("$PORTAL_API/v2/service/serviceShowAll", token)
            ?: getJson("$PORTAL_API/v1/service/list", token)
            ?: return emptyList()
        val collectedIds = fetchCollectedServiceIds(token)
        val result = mutableListOf<ServiceItem>()
        val dataAny = root.opt("data")
        if (dataAny is JSONArray) {
            for (i in 0 until dataAny.length()) {
                val obj = dataAny.optJSONObject(i) ?: continue
                val children = obj.optJSONArray("serviceList") ?: obj.optJSONArray("services")
                if (children != null) {
                    val cat = obj.optString("name", obj.optString("tagName", "校园服务"))
                    for (j in 0 until children.length()) {
                        children.optJSONObject(j)?.let { s ->
                            result.add(parseService(s, cat, collectedIds))
                        }
                    }
                } else {
                    result.add(parseService(obj, obj.optString("tagName", "校园服务"), collectedIds))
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
            val id = arr.optJSONObject(i)?.optString("id").orEmpty()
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
        val id = obj.optString("id", obj.optString("serviceId", ""))
        return ServiceItem(
            id = id,
            name = obj.optString("name", obj.optString("serviceName", "未命名服务")),
            category = obj.optString("categoryName", defaultCat),
            url = obj.optString("serviceUrl", obj.optString("url", "")),
            description = obj.optString("description", obj.optString("summary", "")),
            isCollected = id in collectedIds || obj.optBoolean("isCollect", false)
        )
    }

    suspend fun fetchNews(token: String): List<NewsItem> {
        val root = getJson("$PORTAL_API/v3/cms/newInfos?pageNo=1&pageSize=20", token)
            ?: getJson("$PORTAL_API/v1/cms/content/getHotCms", token)
            ?: return emptyList()
        val arr = root.optJSONObject("data")?.optJSONArray("records")
            ?: root.optJSONArray("data")
            ?: return emptyList()
        val list = mutableListOf<NewsItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                NewsItem(
                    id = o.optString("id", "$i"),
                    title = o.optString("title", "校园资讯"),
                    columnName = o.optString("columnName", "校园公告"),
                    publishTime = o.optString("publishTime", o.optString("createTime", "")),
                    summary = o.optString("summary", ""),
                    contentHtml = o.optString("content", ""),
                    url = o.optString("url", "")
                )
            )
        }
        return list
    }

    suspend fun fetchCurrentWeek(token: String): Int {
        val root = getJson("$PORTAL_API/v1/calendar/share/schedule/getWeekOfTeaching", token) ?: return 1
        val d = root.optJSONObject("data")
        return d?.optInt("week", d.optInt("currentWeek", 1))?.coerceIn(1, 24) ?: 1
    }

    suspend fun fetchScheduleEvents(token: String, week: Int): List<ScheduleEvent> {
        val root = getJson("$PORTAL_API/v1/calendar/share/schedule/getEvents?week=$week", token)
            ?: return emptyList()
        val arr = root.optJSONArray("data") ?: return emptyList()
        val events = mutableListOf<ScheduleEvent>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val startSec = o.optInt("startSection", o.optInt("beginSection", 1)).coerceIn(1, 12)
            val endSec = o.optInt("endSection", startSec + 1).coerceIn(startSec, 12)
            events.add(
                ScheduleEvent(
                    id = o.optString("id", "$i"),
                    title = o.optString("title", o.optString("courseName", "日程")),
                    location = o.optString("address", o.optString("location", "")),
                    teacher = o.optString("teacher", ""),
                    dayOfWeek = o.optInt("dayOfWeek", o.optInt("weekDay", 1)).coerceIn(1, 7),
                    startSection = startSec,
                    endSection = endSec,
                    startTime = o.optString("startTime", ""),
                    endTime = o.optString("endTime", ""),
                    isPersonal = o.optBoolean("isPersonal", false)
                )
            )
        }
        return events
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
        val path = when (category) {
            "done" -> "/v1/transaction/myHandle"
            "apply" -> "/v1/transaction/myApplyAll"
            else -> "/v1/transaction/myTodo"
        }
        val root = getJson("$TASK_API$path?pageNo=1&pageSize=20", token) ?: return emptyList()
        val arr = root.optJSONObject("data")?.optJSONArray("records")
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
