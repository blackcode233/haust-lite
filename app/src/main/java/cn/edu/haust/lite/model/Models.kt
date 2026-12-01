package cn.edu.haust.lite.model

data class UserProfile(
    val accountName: String = "",
    val userName: String = "",
    val department: String = "",
    val identityType: String = "",
    val mobile: String = "",
    val email: String = ""
)

data class CampusCardSummary(
    val ecardBalance: String = "--",
    val bookCount: String = "--",
    val unreadMailCount: String = "--",
    val weatherText: String = "",
    val temperature: String = ""
)

data class ServiceItem(
    val id: String,
    val name: String,
    val category: String,
    val url: String,
    val description: String = "",
    val isCollected: Boolean = false,
    val tokenAccept: String = ""
)

data class NewsItem(
    val id: String,
    val title: String,
    val columnName: String,
    val publishTime: String,
    val summary: String = "",
    val contentHtml: String = "",
    val url: String = ""
)

data class ScheduleEvent(
    val id: String,
    val title: String,
    val location: String,
    val teacher: String = "",
    val dayOfWeek: Int, // 1=Mon .. 7=Sun
    val startSection: Int,
    val endSection: Int,
    val startTime: String = "",
    val endTime: String = "",
    val isPersonal: Boolean = false
)

data class MessageItem(
    val id: String,
    val title: String,
    val content: String,
    val sender: String,
    val sendTime: String,
    val isRead: Boolean,
    val detailUrl: String = ""
)

data class TaskItem(
    val id: String,
    val title: String,
    val status: String,
    val category: String, // todo | done | apply
    val updateTime: String,
    val url: String = ""
)
