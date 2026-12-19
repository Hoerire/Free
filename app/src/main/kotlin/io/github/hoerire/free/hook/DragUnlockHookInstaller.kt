package io.github.hoerire.free.hook

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection

/**
 * 内容拖拽：解除内容传送门的长按拖拽准入限制。
 *
 * 由「系统相关 → 内容拖拽」的应用名单控制（**默认关闭**）：仅名单内的包被改写，
 * 其余应用保持原厂规则。全局补充白名单会随 provider 数放大 binder 载荷，部分机型/应用
 * 在 bind 阶段直接崩溃，因此改为按应用生效。
 *
 * 反编译结论（oplus-services.jar / oplus-framework.jar）：
 *   应用进程 bind 时 OplusViewDragSystemServer#preBindApplication 向
 *   OplusViewDragRusHelper#getPackageDragConfig(pkg) 取配置，取到 null 就直接 return，
 *   应用侧的 OplusViewDragManager#init 也随之提前结束 —— 长按拖拽于是完全不接管。
 *   配置来自 /system_ext/oplus/sys_view_drag_list.xml（可被 /data 下的 RUS 版本覆盖）：
 *     包名 → Activity（窗口标题 contains 匹配）→ 具体 View 类名（getSimpleName() 精确相等）
 *
 * 做法：给每个包补一份通用配置。
 *   · 通用条目的 activityName 用包名 —— findViewDragList 用 windowTitle.contains(name)，
 *     窗口标题形如「包名/Activity」，包名必然命中，等于对所有页面生效；
 *   · ViewDragInfo 只填 viewName + type，其余字段为空时 isEntryNameMatch / isParentMatch /
 *     isExtraInfoMatch 都直接返回 true，不需要额外条件；
 *   · 原厂已登记的应用：将 web 控件追加进其每个 Activity 的控件列表。原厂规则「命中第一条即返回」，
 *     仅追加在末尾无法覆盖「原厂已为该 Activity 登记、但未写 WebView」的页面（浏览器即属此类）；
 *   · 系统按 getSimpleName() 精确匹配，因此名单只能覆盖已知类名。名单**必须保持精简**：
 *     条目随 ApplicationInfo 进入 binder，并按 provider 数放大；堆入长尾类名会使应用
 *     在发布 ContentProvider 时超过 1MB 而 abort（见 CORE_VIEWS 注释）。
 *
 * 两道硬限制（均为应用进程内判定，system_server 无法更改）：
 *   · Compose / 自绘渲染的页面没有标准控件，按类名无法匹配，取不到内容；
 *   · 图片必须能从 ImageView 的 drawable 取到，取不到会被静默丢弃。
 *
 * 只改「能不能拖」，不参与「拖给谁」：投递目标仍由系统自己的规则决定。
 * 游戏模式下不补配置；横屏不做限制。
 */
internal class DragUnlockHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    private var packageClass: Class<*>? = null
    private var activityClass: Class<*>? = null
    private var viewClass: Class<*>? = null
    private var genericViews: List<Any> = emptyList()
    private var webViews: List<Any> = emptyList()

    fun install(classLoader: ClassLoader) {
        val helper = runCatching { classLoader.loadClass(HELPER_CLASS) }.getOrNull()
        if (helper == null) {
            ModuleLog.warn("DRAG_UNLOCK_NO_HELPER")
            return
        }
        packageClass = loadClass(classLoader, PACKAGE_CLASS)
        activityClass = loadClass(classLoader, ACTIVITY_CLASS)
        viewClass = loadClass(classLoader, VIEW_CLASS)
        if (packageClass == null || activityClass == null || viewClass == null) {
            ModuleLog.warn("DRAG_UNLOCK_NO_BEAN")
            return
        }
        genericViews = buildGenericViews(CORE_VIEWS)
        // 原厂条目里补充的即此类配置：网页控件（浏览器文章页缺的正是它）。
        webViews = buildGenericViews(APPEND_VIEWS)
        if (genericViews.isEmpty()) {
            ModuleLog.warn("DRAG_UNLOCK_NO_VIEW")
            return
        }
        val installed = hookConfigProvider(helper) + hookRawXmlProvider(helper)
        if (installed == 0) {
            ModuleLog.warn("DRAG_UNLOCK_NO_METHOD")
        } else {
            // hook 注入成功：纳入安装汇总（诊断模式开启时亦逐条记录），
            // 不再直接写 LSPosed 日志。
            ModuleLog.install("DRAG_UNLOCK_INSTALLED_" + installed)
        }
    }

    /** 配置读取入口：未登记的包补一份通用白名单。 */
    private fun hookConfigProvider(helper: Class<*>): Int {
        val method = OemReflection.findMethod(helper, "getPackageDragConfig", String::class.java) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.freedrag.config")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    if (!configuration.snapshot.dragUnlockActive) return@intercept proceeded
                    // 游戏模式下不补充配置：游戏内的长按优先级更高；横屏不计入。
                    if (environment.inGameMode) return@intercept proceeded
                    val packageName = hookCall.getArg(0) as? String
                    if (!isRewritable(packageName)) return@intercept proceeded
                    // 仅为用户选中的应用补充配置：全局补充会随 provider 数放大 binder 载荷，
                    // 部分机型/应用在 bind 阶段直接崩溃，逐个排查代价过高。
                    if (!isSelected(packageName)) return@intercept proceeded
                    runCatching { withGenericEntry(packageName as String, proceeded) }
                        .getOrElse { exception ->
                            // 逐次调用的诊断，只在诊断模式开启时输出，避免刷屏。
                            ModuleLog.debug(TAG, exception) { "DRAG_UNLOCK_BUILD_FAILED" }
                            proceeded
                        }
                }
            1
        }.getOrElse { exception ->
            ModuleLog.warn("DRAG_UNLOCK_CONFIG_HOOK_FAILED", exception)
            0
        }
    }

    /**
     * 原始 XML：只负责让应用侧的 init 不要提前 return。
     *
     * 系统仅在取得原始 XML 时才初始化拖拽阴影尺寸（OplusViewDragShadowBuilder.init），
     * 否则阴影静态尺寸为 0。内容与补充的通用条目保持一致，避免两套口径。
     */
    private fun hookRawXmlProvider(helper: Class<*>): Int {
        val method = OemReflection.findMethod(helper, "getPackageRawConfigXml", String::class.java) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.freedrag.rawxml")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed() as? String
                    if (!proceeded.isNullOrEmpty()) return@intercept proceeded
                    if (!configuration.snapshot.dragUnlockActive) return@intercept proceeded
                    if (environment.inGameMode) return@intercept proceeded
                    val packageName = hookCall.getArg(0) as? String
                    if (!isRewritable(packageName)) return@intercept proceeded
                    if (!isSelected(packageName)) return@intercept proceeded
                    buildGenericXml(packageName as String)
                }
            1
        }.getOrElse { exception ->
            ModuleLog.warn("DRAG_UNLOCK_RAWXML_HOOK_FAILED", exception)
            0
        }
    }

    private fun isRewritable(packageName: String?): Boolean =
        !packageName.isNullOrEmpty() && packageName !in EXCLUDED_PACKAGES

    /** 名单里的应用才生效；名单为空时 dragUnlockActive 已经为假，这里只做二次确认。 */
    private fun isSelected(packageName: String?): Boolean =
        packageName != null && configuration.snapshot.dragUnlockPackages.contains(packageName)

    /**
     * 在原有白名单末尾追加通用条目。
     *
     * 应用侧 findViewDragList 命中第一条即返回；追加在末尾等价于「原厂精确规则优先，
     * 未覆盖的页面才走通用规则」，不影响已按控件调优的应用。
     */
    private fun withGenericEntry(packageName: String, original: Any?): Any? {
        val packageType = packageClass ?: return original
        val activityType = activityClass ?: return original

        val merged = packageType.getDeclaredConstructor().newInstance()
        packageType.getMethod("setPackageName", String::class.java).invoke(merged, packageName)

        val originalWhite =
            original?.let {
                runCatching { it.javaClass.getMethod("getWhiteList").invoke(it) as? List<*> }
                    .getOrNull()
            }
        // 原厂已将该包登记得较为完整（大型应用常有 30 多个 Activity）时不再追加：
        // 追加操作为「每个 Activity 补一份 web 控件 + 末尾再挂一份通用条目」，条目数随
        // Activity 数线性膨胀，而 bind 载荷随 ApplicationInfo 一同下发。载荷达到 MB 级时
        // 应用会在 bindApplication 阶段反复被杀（error during bind）。
        // 这类大包的原厂规则本身已足够，追加收益远小于风险。
        if (originalWhite != null && originalWhite.size > MAX_APPEND_ACTIVITIES) {
            if (VerboseLog.enabled) {
                ModuleLog.debug(TAG) {
                    "DRAG_UNLOCK_SKIP_LARGE_" + packageName + "_base" + originalWhite.size
                }
            }
            return original
        }
        val whiteList = ArrayList<Any?>()
        if (originalWhite != null) {
            // 原厂条目先行克隆再补 web 控件：findViewDragList 命中第一条即返回；
            // 仅靠末尾通用条目无法覆盖「原厂已登记但未写 WebView」的页面
            // （浏览器为典型场景：文章页的 WebView 被原厂 Activity 规则挡住）。
            for (entry in originalWhite) whiteList.add(withWebViews(entry, activityType))
        }
        whiteList.add(buildGenericActivity(packageName, activityType))
        packageType.getMethod("setWhiteList", List::class.java).invoke(merged, whiteList)

        if (original != null) {
            runCatching {
                val black = original.javaClass.getMethod("getBlackList").invoke(original) as? List<*>
                if (black != null) {
                    packageType.getMethod("setBlackList", List::class.java)
                        .invoke(merged, ArrayList<Any?>(black))
                }
                val global = original.javaClass.getMethod("getConfigDragInfo").invoke(original)
                if (global != null) {
                    packageType.getMethod("setConfigDragInfo", global.javaClass)
                        .invoke(merged, global)
                }
            }
        }
        if (VerboseLog.enabled) {
            ModuleLog.debug(TAG) {
                "DRAG_UNLOCK_CONFIG_" + packageName + "_base" + (originalWhite?.size ?: 0) +
                    "_generic" + genericViews.size +
                    "_entries" + (whiteList.size + (originalWhite?.size ?: 0) * webViews.size)
            }
        }
        return merged
    }

    /**
     * 克隆原厂的 Activity 条目，并在其控件列表末尾补上 web 控件。
     *
     * 只补 web 这一类：原厂条目的属性（parent / brother / type / source）保持原样，
     * 追加项排在最后，已有规则优先级不变，只覆盖它没登记的网页控件。
     */
    private fun withWebViews(entry: Any?, activityType: Class<*>): Any? {
        if (entry == null) return null
        val existing =
            runCatching { entry.javaClass.getMethod("getViewDragInfoList").invoke(entry) as? List<*> }
                .getOrNull() ?: return entry
        val merged = ArrayList<Any?>(existing)
        merged.addAll(webViews)
        val clone = runCatching {
            activityType.getDeclaredConstructor().newInstance().also { copy ->
                val name = entry.javaClass.getMethod("getActivityName").invoke(entry) as? String
                activityType.getMethod("setActivityName", String::class.java).invoke(copy, name)
                activityType.getMethod("setViewDragInfoList", List::class.java).invoke(copy, merged)
            }
        }.getOrNull() ?: return entry
        return clone
    }

    private fun buildGenericActivity(packageName: String, activityType: Class<*>): Any {
        val activity = activityType.getDeclaredConstructor().newInstance()
        // 使用包名而非空串：应用侧判断 activityName 是否出现在窗口标题中（WindowManager 标题
        // 形如 "包名/Activity"），包名必然命中，且非空字符串不会在解析/传参时退化为 null。
        // 不可写空串：配置经 XML 重解析时空属性会被解析为 null，
        // findViewDragList 中 title.contains(null) 直接抛 NPE，应用在触摸时崩溃。
        activityType.getMethod("setActivityName", String::class.java).invoke(activity, packageName)
        activityType.getMethod("setViewDragInfoList", List::class.java)
            .invoke(activity, ArrayList<Any?>(genericViews))
        return activity
    }

    /** 按 (类名, 类型) 批量构造 ViewDragInfo；表尽量精简，见 CORE_VIEWS 注释。 */
    private fun buildGenericViews(
        source: List<Pair<String, String>>,
    ): List<Any> {
        val viewType = viewClass ?: return emptyList()
        val constructor = runCatching { viewType.getDeclaredConstructor() }.getOrNull() ?: return emptyList()
        val nameSetter =
            runCatching { viewType.getMethod("setViewName", String::class.java) }.getOrNull()
                ?: return emptyList()
        val typeSetter =
            runCatching { viewType.getMethod("setType", String::class.java) }.getOrNull()
                ?: return emptyList()
        return source.mapNotNull { (name, type) ->
            runCatching {
                constructor.newInstance().also {
                    nameSetter.invoke(it, name)
                    typeSetter.invoke(it, type)
                }
            }.getOrNull()
        }
    }

    /**
     * 合成原始 XML：**只用来让应用侧的 init 跑起来**，不参与匹配。
     *
     * preBindApplication 中存在分界：原始 XML 长度 ≥ 0x2000 会被压缩为 gz 下发，
     * 应用侧走「解压 + 重新解析」流程，并用解析结果**覆盖**注入侧传入的配置对象；
     * 小于 0x2000 时仅作为字符串保存，配置对象是唯一匹配依据。
     *
     * 因此此处刻意不将控件表写入 XML：写入必然超过 8KB，等于把匹配交给解析器
     * （属性缺失会被解析为 null，匹配必然失效）。保持短小，以配置对象为准。
     */
    private fun buildGenericXml(packageName: String): String = buildString {
        append("<packageConfig><whiteList><package name=\"")
        append(packageName)
        append("\"><activity name=\"")
        append(packageName)
        append("\"/></package></whiteList></packageConfig>")
    }

    private fun loadClass(loader: ClassLoader, name: String): Class<*>? =
        runCatching { loader.loadClass(name) }.getOrNull()
            ?: runCatching { Class.forName(name, false, loader) }.getOrNull()

    private companion object {
        const val TAG = "DragUnlock"
        const val HELPER_CLASS = "com.android.server.viewdrag.OplusViewDragRusHelper"
        const val PACKAGE_CLASS = "android.view.viewdrag.bean.PackageDragConfigInfo"
        const val ACTIVITY_CLASS = "android.view.viewdrag.bean.ActivityDragInfo"
        const val VIEW_CLASS = "android.view.viewdrag.bean.ViewDragInfo"

        /**
         * 原厂 Activity 条目超过这个数就不再追加。
         *
         * 注入侧的追加为「每个 Activity 补一份 web 控件表 + 末尾再挂一份通用条目」，
         * 条目数随 Activity 数线性膨胀；这些条目随 ApplicationInfo 进入 binder，
         * 超过 1MB 时应用会绑定失败。登记了
         * 如此多 Activity 的包，原厂覆盖已较完整，兜底收益远小于风险。
         */
        const val MAX_APPEND_ACTIVITIES = 8

        /**
         * 不参与「内容拖拽」的包。
         *
         * 桌面与系统界面以长按承担排序/编辑操作，其图标大量由 ImageView/TextView 承载；
         * 纳入白名单会与系统自身的长按手势冲突。设置页同理，长按条目易被误触。
         */
        val EXCLUDED_PACKAGES = setOf(
            "android",
            KnownPackages.SYSTEM_UI,
            "com.android.settings",
            KnownPackages.LAUNCHER,
            KnownPackages.LAUNCHER3,
            KnownPackages.OPLUS_LAUNCHER,
        )

        /**
         * 核心控件表（类名 → 拖拽类型）。
         *
         * **不要在此堆入长尾类名。** 该表随 ApplicationInfo 进入 binder，而应用发布
         * ContentProvider 时每个 ProviderInfo 均携带一份 ApplicationInfo，条目数会被
         * 「provider 数」放大。284 条通用控件 × 多个 provider 即超过 1MB 上限，
         * 应用在 Application.onCreate 阶段直接 abort（梦幻西游的 TransactionTooLargeException
         * 即由此产生）。仅保留覆盖面最高的文本/图片/网页控件。
         */
        val CORE_VIEWS = listOf(
            "TextView" to "text",
            "AppCompatTextView" to "text",
            "ImageView" to "image",
            "AppCompatImageView" to "image",
            "WebView" to "web",
            "X5WebView" to "web",
            "SimpleDraweeView" to "image",
            "CircleImageView" to "image",
            "ReactTextView" to "text",
            "ReactImageView" to "image",
        )

        /**
         * 追加到原厂 Activity 条目里的网页控件。
         *
         * 仅补充网页一类：浏览器文章页缺少的正是它。条目数会乘以 Activity 数，
         * 因此同样保持个位数。
         */
        val APPEND_VIEWS = listOf(
            "WebView" to "web",
            "X5WebView" to "web",
            "WebViewAndroid" to "web",
            "BrowserWebViewEx" to "web",
        )
    }
}