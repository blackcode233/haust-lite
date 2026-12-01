package cn.edu.haust.lite.data

import cn.edu.haust.lite.model.CampusCardSummary
import cn.edu.haust.lite.model.MessageItem
import cn.edu.haust.lite.model.NewsItem
import cn.edu.haust.lite.model.ScheduleEvent
import cn.edu.haust.lite.model.ServiceItem
import cn.edu.haust.lite.model.TaskItem

/**
 * Built-in offline preview dataset so users can explore the UI and interactions
 * even before signing in or when off campus network.
 */
object DemoRepository {
    val summary = CampusCardSummary(
        ecardBalance = "¥128.50",
        bookCount = "2 本",
        unreadMailCount = "3 封",
        weatherText = "晴",
        temperature = "18°C"
    )

    val services = listOf(
        ServiceItem("s1", "教务系统", "教学教务", "https://i.haust.edu.cn/", "课表、成绩、选课与考试安排", true),
        ServiceItem("s2", "成绩查询", "教学教务", "https://i.haust.edu.cn/", "学期课程成绩与绩点查询", true),
        ServiceItem("s3", "校园一卡通", "生活服务", "https://i.haust.edu.cn/", "余额查询、流水与充值", true),
        ServiceItem("s4", "宿舍电费", "生活服务", "https://i.haust.edu.cn/", "宿舍购电与余额提醒", true),
        ServiceItem("s5", "图书借阅", "图书科研", "https://i.haust.edu.cn/", "馆藏检索与借阅续借", false),
        ServiceItem("s6", "空教室查询", "教学教务", "https://i.haust.edu.cn/", "开元/西苑校区空闲教室", false),
        ServiceItem("s7", "请假审批", "学生事务", "https://transaction.haust.edu.cn/ttc/", "线上请销假流程办理", false),
        ServiceItem("s8", "校园网自助", "网络信息", "https://i.haust.edu.cn/", "宽带续费、解绑与流量查询", false),
        ServiceItem("s9", "校历查询", "教学教务", "https://i.haust.edu.cn/", "本学期教学周与放假安排", false),
        ServiceItem("s10", "后勤报修", "生活服务", "https://i.haust.edu.cn/", "宿舍水电与设施维修申请", false)
    )

    val news = listOf(
        NewsItem(
            id = "n1",
            title = "关于开展本学期期末考试考务安排的通知",
            columnName = "教务公告",
            publishTime = "今天 09:30",
            summary = "请各位同学提前核对个人考试时间与考场地点，携带校园一卡通及身份证准时参加考试。"
        ),
        NewsItem(
            id = "n2",
            title = "开元校区图书馆期末复习周延长开放时间公告",
            columnName = "校园通知",
            publishTime = "昨天 16:20",
            summary = "即日起至期末考试结束，开元校区图书馆自习室开放时间延长至每日 22:30。"
        ),
        NewsItem(
            id = "n3",
            title = "关于冬季宿舍用电安全及暖气报修通道的温馨提示",
            columnName = "后勤服务",
            publishTime = "3 天前",
            summary = "如遇暖气不热或电路故障，可通过服务大厅「后勤报修」一键提交工单。"
        )
    )

    val schedule = listOf(
        ScheduleEvent("e1", "高等数学(上)", "公教1-203", "王教授", 1, 1, 2, "08:00", "09:40"),
        ScheduleEvent("e2", "数据结构与算法", "公教3-405", "李老师", 1, 3, 4, "10:00", "11:40"),
        ScheduleEvent("e3", "大学英语", "公教2-108", "张老师", 2, 1, 2, "08:00", "09:40"),
        ScheduleEvent("e4", "计算机组成原理", "工科4-302", "赵教授", 2, 5, 6, "14:00", "15:40"),
        ScheduleEvent("e5", "操作系统实验", "实验楼B-501", "刘老师", 3, 3, 4, "10:00", "11:40"),
        ScheduleEvent("e6", "概率论与数理统计", "公教1-306", "陈老师", 4, 1, 2, "08:00", "09:40"),
        ScheduleEvent("e7", "软件工程导论", "公教4-201", "周教授", 5, 3, 4, "10:00", "11:40")
    )

    val messages = listOf(
        MessageItem("m1", "一卡通消费提醒", "您在开元二食堂消费 ¥12.50，当前余额 ¥128.50。", "校园卡中心", "今天 12:15", false),
        MessageItem("m2", "图书即将到期提醒", "您借阅的《深入理解计算机系统》将于 3 天后到期，请及时归还或续借。", "图书馆", "昨天 08:00", false),
        MessageItem("m3", "选课结果确认通知", "下学期体育专项选课结果已公布，请前往教务系统查看。", "教务处", "3 天前", true)
    )

    val tasks = listOf(
        TaskItem("t1", "奖学金评定材料核对", "待处理", "todo", "今天 10:00"),
        TaskItem("t2", "实验室安全准入考试", "待处理", "todo", "昨天 14:30"),
        TaskItem("t3", "学生证火车票优惠卡充磁申请", "已办结", "done", "11-20"),
        TaskItem("t4", "校外实习备案申请", "审批中", "apply", "11-28")
    )
}
