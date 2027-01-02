package io.github.hoerire.free.bubble.clone

import android.app.BroadcastOptions
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Process
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import io.github.hoerire.free.config.KnownPackages
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import android.content.pm.LauncherApps
import android.os.UserHandle
import android.os.UserManager
import androidx.core.graphics.drawable.toBitmap
import android.os.Parcel
import io.github.hoerire.free.bubble.coordinator.BubbleIdentity

/** 一个分身条目：包名 + 用户 + 标签 + 图标。 */
internal data class CloneApp(
    val packageName: String,
    val userId: Int,
    val label: String,
    val icon: Bitmap?,
) {
    val key: String get() = "$packageName#$userId"
    val identity: BubbleIdentity get() = BubbleIdentity(packageName, userId)
}

/**
 * 分身目录的跨进程协议。
 *
 * SystemUI 扫不到模块应用能读的位置，所以把结果编成字符串行随广播带过来：
 * 每行形如 `pkg \u0001 uid \u0001 label(Base64) \u0001 iconPng(Base64)`。
 * 标签与图标都走 Base64，避免应用名里的分隔符破坏协议。
 */
internal object CloneCatalogProtocol {
    const val ACTION_CATALOG = "io.github.hoerire.free.action.CLONE_CATALOG"
    const val ACTION_REQUEST = "io.github.hoerire.free.action.CLONE_CATALOG_REQUEST"
    const val EXTRA_ENTRIES = "clone_entries"
    const val EXTRA_REQUEST_ID = "clone_request_id"
    const val EXTRA_REQUESTER_PACKAGE = "requester_package"
    const val MODULE_PACKAGE = KnownPackages.MODULE

    private const val SEPARATOR = '\u0001'
    private const val MAX_ENTRIES = 64
    private const val MAX_LABEL_BYTES = 512
    private const val MAX_ICON_BYTES = 64 * 1024

    fun encode(entries: List<CloneApp>): ArrayList<String> =
        entries.take(MAX_ENTRIES).mapNotNull { entry ->
            runCatching {
                val label = entry.label.ifBlank { entry.packageName }.encodeUtf8()
                if (label.length > MAX_LABEL_BYTES) return@runCatching null
                val icon = entry.icon?.let(::encodeIcon).orEmpty()
                "${entry.packageName}$SEPARATOR${entry.userId}$SEPARATOR$label$SEPARATOR$icon"
            }.getOrNull()
        }.toCollection(ArrayList(entries.size))

    fun decode(raw: List<String>?): List<CloneApp> =
        raw.orEmpty().mapNotNull { line ->
            val parts = line.split(SEPARATOR)
            if (parts.size < 4) return@mapNotNull null
            val packageName = parts[0]
            val userId = parts[1].toIntOrNull() ?: return@mapNotNull null
            if (packageName.isEmpty() || userId <= 0) return@mapNotNull null
            val label = decodeUtf8(parts[2]) ?: packageName
            CloneApp(packageName, userId, label, decodeIcon(parts[3]))
        }.distinctBy { it.key }

    private fun encodeIcon(bitmap: Bitmap): String? =
        runCatching {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            val bytes = out.toByteArray()
            if (bytes.size > MAX_ICON_BYTES) "" else Base64.encodeToString(bytes, Base64.NO_WRAP)
        }.getOrDefault("")

    private fun decodeIcon(encoded: String): Bitmap? {
        if (encoded.isEmpty()) return null
        return runCatching {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    private fun String.encodeUtf8(): String =
        Base64.encodeToString(toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun decodeUtf8(encoded: String): String? =
        runCatching {
            String(Base64.decode(encoded, Base64.NO_WRAP), Charsets.UTF_8)
        }.getOrNull()
}

/** 主线程使用：自动请求共用在途结果；手动重试或超时重发后，只认最新一轮。 */
internal class CloneCatalogRequests {
    private var latest = 0L
    // 旧版回执可解除自动请求节流，但不能替本轮编号回执结算。
    private var eligibleId: Long? = null
    private var sentAt: Long? = null
    private var tagged = false

    fun begin(now: Long, manual: Boolean): Long? {
        val pending = sentAt
        if (!manual && pending != null && now - pending < 15_000L) return null
        sentAt = now
        latest = maxOf(now, latest + 1)
        eligibleId = latest
        return latest
    }

    fun failed(id: Long) {
        if (id != eligibleId) return
        eligibleId = null
        sentAt = null
    }

    fun accept(id: Long): Boolean {
        // 兼容仍在启动时主动发布的版本；编号 0 不能结算已有请求。
        if (id == 0L) return latest == 0L
        // 兼容还没重启的旧发布器。收到带编号的应答后，不再让旧无编号应答覆盖它。
        if (id == -1L) {
            if (tagged) return false
        } else {
            if (id != eligibleId) return false
            eligibleId = null
            tagged = true
        }
        sentAt = null
        return true
    }
}

/**
 * 模块应用侧的分身目录缓存。
 *
 * 只负责「拿到并记住」：扫描在 SystemUI 做（只有特权进程能枚举其他用户），
 * 这里订阅一条广播、落一份磁盘缓存，界面直接读 StateFlow。
 */
internal class CloneCatalogRepository(context: Context) {
    private val appContext = context.applicationContext
    private val preferences =
        appContext.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)
    private val requests = CloneCatalogRequests()
    private val mutableClones = MutableStateFlow(loadCached())
    val clones: StateFlow<List<CloneApp>> = mutableClones.asStateFlow()

    private val receiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: android.content.Intent?) {
                if (intent?.action != CloneCatalogProtocol.ACTION_CATALOG) return
                // 仅接受 SystemUI 目录发布器（或系统进程）的 UID：导出接收器不校验发送方时，
                // 任意应用可伪造分身条目写入缓存。
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
                if (!isTrustedCatalogSender(senderUid)) {
                    Log.w(TAG, "CLONE_CATALOG_FOREIGN_SENDER_$senderUid", null)
                    return
                }
                if (!requests.accept(intent.getLongExtra(CloneCatalogProtocol.EXTRA_REQUEST_ID, -1L))) return
                val entries =
                    CloneCatalogProtocol.decode(
                        intent.getStringArrayListExtra(CloneCatalogProtocol.EXTRA_ENTRIES),
                    )
                if (entries.isEmpty() && mutableClones.value.isNotEmpty()) return
                preferences
                    .edit()
                    .putString(KEY_CACHE, CloneCatalogProtocol.encode(entries).joinToString("\n"))
                    .apply()
                mutableClones.value = entries
            }
        }

    init {
        runCatching {
            appContext.registerReceiver(
                receiver,
                android.content.IntentFilter(CloneCatalogProtocol.ACTION_CATALOG),
                Context.RECEIVER_EXPORTED,
            )
        }
    }

    /** 向 SystemUI 要一份最新目录；界面打开或下拉刷新时调用。 */
    fun refresh(manual: Boolean) {
        val id = requests.begin(android.os.SystemClock.elapsedRealtime(), manual) ?: return
        runCatching {
            val intent =
                android.content.Intent(CloneCatalogProtocol.ACTION_REQUEST)
                    // 扫描在 SystemUI 进程（持有 MANAGE_USERS），不经过 system_server。
                    .setPackage(KnownPackages.SYSTEM_UI)
                    .putExtra(CloneCatalogProtocol.EXTRA_REQUEST_ID, id)
                    .putExtra(
                        CloneCatalogProtocol.EXTRA_REQUESTER_PACKAGE,
                        CloneCatalogProtocol.MODULE_PACKAGE,
                    )
            // 公开发送方 UID：SystemUI 发布器据此只接受模块应用的目录请求。
            val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            appContext.sendBroadcast(intent, null, options)
        }.onFailure { requests.failed(id) }
    }

    private fun loadCached(): List<CloneApp> {
        val raw = preferences.getString(KEY_CACHE, null) ?: return emptyList()
        return CloneCatalogProtocol.decode(raw.split('\n'))
    }

    /** 发送方校验：SystemUI（目录发布器所在进程）或系统进程；以 UID 为准，避免伪造包名绕过。 */
    private fun isTrustedCatalogSender(senderUid: Int): Boolean {
        if (senderUid < 0) return false
        if (senderUid == Process.SYSTEM_UID) return true
        val packages =
            runCatching { appContext.packageManager.getPackagesForUid(senderUid) }.getOrNull()
                ?: return false
        return packages.any { it == KnownPackages.SYSTEM_UI }
    }

    private companion object {
        const val STORE_NAME = "free_clone_catalog"
        const val KEY_CACHE = "entries"
        const val TAG = "FreeCloneCatalog"
    }
}

/**
 * SystemUI 侧的分身目录发布器。
 *
 * 启动时只注册请求接收器。模块应用在气泡应用范围、滚动通知过滤和底角应用等页面
 * 按需请求目录；SystemUI 收到有效请求后在后台扫描，将结果定向发回 [CloneCatalogRepository]。
 * 这条请求链路不依赖 system_server 的独立目录扫描。
 */
internal class CloneCatalogPublisher(
    private val context: Context,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val started = AtomicBoolean(false)
    private val executor =
        Executors.newSingleThreadExecutor { task -> Thread(task, "Free-BubbleClones") }
    private val scanner = CloneCatalogScanner(context, logger)

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != CloneCatalogProtocol.ACTION_REQUEST) return
                // 仅接受模块应用（目录请求发起方）或系统进程的 UID：requester_package 字符串
                // 可伪造，单靠它任意应用可触发分身扫描。
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
                if (!isTrustedRequestSender(senderUid)) {
                    logger("BUBBLE_CLONE_REQUEST_FOREIGN_SENDER_$senderUid", null)
                    return
                }
                if (intent.getStringExtra(CloneCatalogProtocol.EXTRA_REQUESTER_PACKAGE) !=
                    CloneCatalogProtocol.MODULE_PACKAGE
                ) {
                    return
                }
                requestPublish(intent.getLongExtra(CloneCatalogProtocol.EXTRA_REQUEST_ID, 0L))
            }
        }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        runCatching {
            context.registerReceiver(
                receiver,
                IntentFilter(CloneCatalogProtocol.ACTION_REQUEST),
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { logger("BUBBLE_CLONE_RECEIVER_FAILED", it) }
    }

    private fun requestPublish(id: Long) {
        executor.execute {
            runCatching { publish(scanner.scan(), id) }
                .onFailure { logger("BUBBLE_CLONE_SCAN_FAILED", it) }
        }
    }

    /** 发送方校验：模块应用（CloneCatalogRepository.refresh 所在进程）或系统进程；以 UID 为准。 */
    private fun isTrustedRequestSender(senderUid: Int): Boolean {
        if (senderUid < 0) return false
        if (senderUid == Process.SYSTEM_UID) return true
        val packages =
            runCatching { context.packageManager.getPackagesForUid(senderUid) }.getOrNull()
                ?: return false
        return packages.any { it == CloneCatalogProtocol.MODULE_PACKAGE }
    }

    private fun publish(entries: List<CloneApp>, id: Long) {
        val intent =
            Intent(CloneCatalogProtocol.ACTION_CATALOG)
                .setPackage(CloneCatalogProtocol.MODULE_PACKAGE)
                .putExtra(CloneCatalogProtocol.EXTRA_REQUEST_ID, id)
                .putStringArrayListExtra(
                    CloneCatalogProtocol.EXTRA_ENTRIES,
                    CloneCatalogProtocol.encode(entries),
                )
        // 公开发送方 UID：模块应用接收端据此只接受 SystemUI 的目录应答。
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        context.sendBroadcast(intent, null, options)
        logger("BUBBLE_CLONE_CATALOG_" + entries.size, null)
    }
}

/**
 * 分身扫描：只在持有 MANAGE_USERS 的进程里跑。
 *
 * SystemUI 以系统 uid 运行并持有 `MANAGE_USERS`，所以扫描直接放在气泡子系统自己的进程里，
 * 不依赖 system_server 侧的实现——安装模块后重启一次 SystemUI 即可取得画像。
 * 扫描在后台线程执行；图标压缩到 72px；结果上限 64 条。
 */
internal class CloneCatalogScanner(
    private val context: Context,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    fun scan(): List<CloneApp> {
        val userManager = context.getSystemService(UserManager::class.java) ?: return emptyList()
        val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return emptyList()
        val density =
            runCatching { context.resources.displayMetrics.densityDpi }.getOrDefault(320)
        val result = ArrayList<CloneApp>()
        val selfUserId = runCatching { Process.myUid() / PER_USER_RANGE }.getOrDefault(0)
        for ((userId, user) in usersOf(userManager)) {
            if (userId == selfUserId) continue
            val activities =
                runCatching { launcherApps.getActivityList(null, user) }
                    .getOrElse {
                        logger("BUBBLE_CLONE_USER_FAILED", it)
                        continue
                    }
            for (info in activities.sortedBy { it.componentName.packageName }) {
                if (result.size >= MAX_ENTRIES) break
                val packageName = info.componentName.packageName
                if (result.any { it.packageName == packageName && it.userId == userId }) {
                    continue
                }
                val label =
                    runCatching { info.label?.toString()?.trim().orEmpty() }
                        .getOrDefault("")
                        .ifBlank { packageName }
                val icon =
                    runCatching {
                        info.getBadgedIcon(density).toBitmap(ICON_PX, ICON_PX)
                    }.getOrNull()
                result += CloneApp(packageName, userId, label, icon)
            }
        }
        return result
    }

    /**
     * `UserManager.getUsers()` 是隐藏 API；SystemUI 属于系统应用，隐藏 API 限制不生效。
     *
     * 返回元素类型随 ROM 而异：AOSP 为 `UserHandle`，ColorOS 为 `UserInfo`。两种都支持，
     * 因为把后者强转成前者会抛 `ClassCastException`。
     */
    private fun usersOf(userManager: UserManager): List<Pair<Int, UserHandle>> {
        val raw: List<*> =
            runCatching {
                val method = UserManager::class.java.getMethod("getUsers")
                method.invoke(userManager) as? List<*> ?: emptyList<Any?>()
            }.getOrElse {
                logger("BUBBLE_CLONE_USERS_FAILED", it)
                return emptyList()
            }
        return raw.mapNotNull { item ->
            when (item) {
                is UserHandle -> userIdOf(item).takeIf { it > 0 }?.let { it to item }
                null -> null
                else -> {
                    val id =
                        runCatching {
                            val field = item.javaClass.getField("id")
                            field.getInt(item)
                        }.getOrElse {
                            runCatching {
                                item.javaClass.getMethod("getIdentifier").invoke(item) as Int
                            }.getOrDefault(-1)
                        }
                    if (id > 0) {
                        id to UserHandle.getUserHandleForUid(id * PER_USER_RANGE)
                    } else {
                        null
                    }
                }
            }
        }
    }

    /** `UserHandle.getIdentifier()` 在 android.jar 里没有，但运行时存在；兜底按 mHandle 折算。 */
    private fun userIdOf(user: UserHandle): Int =
        runCatching {
            val method = UserHandle::class.java.getMethod("getIdentifier")
            method.invoke(user) as Int
        }.getOrElse { runCatching { user.hashCode() / PER_USER_RANGE }.getOrDefault(0) }

    private companion object {
        const val MAX_ENTRIES = 64
        const val ICON_PX = 72
        const val PER_USER_RANGE = 100000
    }
}

/**
 * 分身通知「深链 Intent」的中转格式：system_server 写入，SystemUI 读取。
 *
 * 背景：分身通知的 `contentIntent` 由分身实例（user 998）签发，但 SystemUI 手里只有一个
 * 不透明的 `PendingIntent`；直接 `send()` 会按 `PendingIntentRecord.key.userId` 落到主用户
 * 应用上，拿不到聊天参数。唯一正确的做法是拿到记录里的原始 Intent，在目标用户上下文里
 * 重建一个 `PendingIntent` 再发送（见 [io.github.hoerire.free.hook.notification.NotificationCloneCaptureHook]）。
 *
 * 通道沿用 `ModulePreferences.KEY_PRE_SLEEP_ARMED` 的先例：`Settings.Global` 单键多行。
 * 只做**序列化 + 混淆**，不做加密——任何应用都能读到 Global 设置，这里的定位是
 * 「短命缓存」：条目 10 分钟过期、写入侧顺手清理、最多 6 条，且只收录白名单内的分身通知。
 *
 * 序列化用 `Parcel.marshall`：Intent 里的 extras 在 SystemUI 侧保持惰性（不被反序列化成对象），
 * 因此模块进程无需加载应用自定义的 Parcelable 类，避免反序列化失败。
 */
internal object CloneDeepLinkStore {
    /** 条目存活时间；过期条目不再被采用，写入侧顺手清掉。 */
    const val TTL_MS = 10 * 60 * 1000L

    /** 同时保留的条目上限：够覆盖几条并发的会话通知，又不至于把设置撑大。 */
    private const val MAX_ENTRIES = 6

    /** 单条 Intent 的序列化上限；超过就放弃这条（宁可退回旧行为，也不写一个巨型设置）。 */
    private const val MAX_PAYLOAD_BYTES = 8 * 1024

    private const val FIELD = '\t'
    private const val LINE = '\n'

    /** 混淆掩码：仅防止在设置中直接读出，不是加密，见类注释。 */
    private val MASK = "free.clone.deeplink.v1".toByteArray(Charsets.UTF_8)

    /** 还原出的一条深链：原始 Intent + 它所属的用户。 */
    data class Entry(val intent: Intent, val userId: Int)

    /**
     * 取回结果。
     *
     * 失败原因单独返回：该通道跨两个进程，出问题时日志必须能区分「未写入」
     * 「key 不匹配」「用户不匹配」与「载荷损坏」，否则排查无法定位。
     */
    data class Lookup(val entry: Entry?, val reason: String) {
        val hit: Boolean get() = entry != null
    }

    /**
     * 编码一条记录。
     *
     * @return 单行记录；Intent 无法序列化或过大时返回 null（调用方放弃本次捕获）。
     */
    fun encodeLine(notificationKey: String, intent: Intent, userId: Int, now: Long): String? {
        if (notificationKey.isEmpty()) return null
        if (notificationKey.contains(FIELD) || notificationKey.contains(LINE)) return null
        val payload = pack(intent) ?: return null
        return listOf(
            (now + TTL_MS).toString(),
            userId.toString(),
            notificationKey,
            payload,
        ).joinToString(FIELD.toString())
    }

    /** 同一通知同一个 Intent 已经记录过：不必重复写设置（应用常持续更新同一条通知）。 */
    fun containsIdentical(raw: String?, line: String, now: Long): Boolean {
        val row = Row.parse(line) ?: return false
        return rows(raw, now).any {
            it.notificationKey == row.notificationKey && it.payload == row.payload
        }
    }

    /** 合并一条新记录：替换同 key 的旧记录、丢掉过期项、裁剪到上限。 */
    fun merge(raw: String?, line: String, now: Long): String {
        val row = Row.parse(line) ?: return raw.orEmpty()
        val kept = rows(raw, now).filterNot { it.notificationKey == row.notificationKey }
        return (kept + row).takeLast(MAX_ENTRIES).joinToString(LINE.toString()) { it.join() }
    }

    /**
     * 按通知 key 取回深链。
     *
     * 仅采用来源用户一致的记录：记录中的 userId 与气泡身份不符时不使用（退回旧行为），
     * 避免把其它实例的会话开进本实例。
     */
    fun lookup(raw: String?, notificationKey: String, userId: Int, now: Long): Lookup {
        if (raw.isNullOrEmpty()) return Lookup(null, "EMPTY")
        val row = rows(raw, now).lastOrNull { it.notificationKey == notificationKey }
            ?: return Lookup(null, "NOENTRY")
        if (userId <= 0 || row.userId != userId) return Lookup(null, "USER")
        val intent = unpack(row.payload) ?: return Lookup(null, "DECODE")
        return Lookup(Entry(intent, row.userId), "OK")
    }

    private fun rows(raw: String?, now: Long): List<Row> =
        raw
            ?.split(LINE)
            ?.mapNotNull { Row.parse(it) }
            ?.filter { it.expiresAt > now }
            .orEmpty()

    private fun pack(intent: Intent): String? {
        val parcel = Parcel.obtain()
        return try {
            intent.writeToParcel(parcel, 0)
            val data = parcel.marshall()
            if (data.isEmpty() || data.size > MAX_PAYLOAD_BYTES) {
                null
            } else {
                Base64.encodeToString(mask(data), Base64.NO_WRAP)
            }
        } catch (_: RuntimeException) {
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun unpack(payload: String): Intent? {
        val parcel = Parcel.obtain()
        return try {
            val data = mask(Base64.decode(payload, Base64.NO_WRAP))
            parcel.unmarshall(data, 0, data.size)
            parcel.setDataPosition(0)
            Intent.CREATOR.createFromParcel(parcel)
        } catch (_: RuntimeException) {
            null
        } finally {
            parcel.recycle()
        }
    }

    /** 对称掩码：同一份字节乘两次即还原。 */
    private fun mask(data: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        for (index in data.indices) {
            out[index] = (data[index].toInt() xor MASK[index % MASK.size].toInt()).toByte()
        }
        return out
    }

    /** 单行记录：过期时刻、所属用户、通知 key、序列化载荷。 */
    private class Row(
        val expiresAt: Long,
        val userId: Int,
        val notificationKey: String,
        val payload: String,
    ) {
        fun join(): String =
            listOf(expiresAt, userId, notificationKey, payload).joinToString(FIELD.toString())

        companion object {
            fun parse(line: String): Row? {
                if (line.isEmpty()) return null
                val parts = line.split(FIELD)
                if (parts.size != 4) return null
                val expiresAt = parts[0].toLongOrNull() ?: return null
                val userId = parts[1].toIntOrNull() ?: return null
                if (parts[2].isEmpty() || parts[3].isEmpty()) return null
                return Row(expiresAt, userId, parts[2], parts[3])
            }
        }
    }
}
