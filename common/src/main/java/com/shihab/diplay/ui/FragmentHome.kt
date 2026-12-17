package com.shihab.diplay.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.shihab.diplay.AirPlayPersistence
import com.shihab.diplay.DiPlayPreferences
import com.shihab.diplay.connect.ShellNetworkActions
import com.shihab.diplay.host.R
import com.shihab.diplay.orchestration.WirelessHotspotMode
import com.shihab.diplay.ui.settings.GlassSettingsRows
import com.shihab.diplay.ui.theme.ShellShape
import com.shihab.diplay.ui.theme.ShellSpacing
import com.shihab.diplay.ui.theme.ShellStroke
import com.shihab.diplay.util.AppLog

/**
 * 主页：连接与车机应用左右铺满（竖屏则上下）。
 * 状态和时钟在壳层顶栏，这里不再叠一条主操作带。
 */
/**
 * Writes LinearLayout gravity without calling getGravity(). API 19 and the CS75 ROM do not
 * implement that accessor; reading the Kotlin `gravity` property crashes the main thread.
 */
internal object LinearLayoutGravity {
    fun apply(
        current: Int?,
        target: Int,
        writeField: (Int) -> Unit,
        requestLayout: () -> Unit,
        setGravity: (Int) -> Unit,
    ) {
        if (current != null) {
            if (current != target) {
                writeField(target)
                requestLayout()
            }
            return
        }
        setGravity(target)
    }
}

class FragmentHome : Fragment() {

    private val handler = Handler(Looper.getMainLooper())
    private var tabSnapshot: String? = null
    private val tick = object : Runnable {
        override fun run() {
            if (!isAdded) return
            val snap = connectionSnapshot()
            // 局域网列表自己按系统扫描节奏刷新，状态没变时也不要拆掉连接区。
            if (wifiListLive || snap == tabSnapshot) refreshChrome() else refresh()
            handler.postDelayed(this, 1_000L)
        }
    }
    /** 局域网 Wi‑Fi 列表正在显示。为 true 时 1 秒状态刷新不重建该列表。 */
    internal var wifiListLive = false
    private val host get() = requireActivity() as DiPlayHost

    private var bluetoothDeviceText: TextView? = null
    private lateinit var disconnectBtn: Button
    private lateinit var disconnectDivider: View
    private lateinit var heroBtn: ConnectOrb
    private lateinit var flowView: ConnectFlowView
    private lateinit var heroMain: TextView

    internal var currentTab = "direct"
    private lateinit var tabContent: LinearLayout
    private val tabButtons = mutableMapOf<String, View>()
    private val appGridUi = HomeAppGrid(this, handler)
    private val connectionTabs = HomeConnectionTabs(this)
    /** 车机应用安装 / 卸载 / 更新时重绘应用网格。跟随可见性启停；惰性创建避免成员初始化时 requireContext 崩溃。 */
    private var appInstallWatcher: AppInstallWatcher? = null

    private fun dp(v: Int) = GlassColors.dp(requireContext(), v)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val ctx = requireContext()
        val pad = LayoutMetrics.pagePad(ctx)
        val gap = LayoutMetrics.homeColumnGap(ctx)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0)
            setPadding(pad, pad, pad, pad)
        }
        val wide = LayoutMetrics.isWide(ctx)
        val below = LinearLayout(ctx).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        val modeLp = if (wide) {
            LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f,
            )
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        below.addView(buildModeCard(ctx), modeLp)
        below.addView(SpindleDivider(ctx).apply { vertical = wide }, if (wide) {
            LinearLayout.LayoutParams(gap, ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, gap)
        })
        val appsLp = if (wide) {
            LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f,
            )
        } else {
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                LayoutMetrics.homeAppsStripH(ctx),
            )
        }
        below.addView(appGridUi.buildAppListCard(ctx), appsLp)
        root.addView(below, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))
        return root
    }

    override fun onResume() {
        super.onResume()
        startAppInstallWatcher()
        when {
            tabSnapshot == null -> refresh()
            wifiListLive || connectionSnapshot() == tabSnapshot -> refreshChrome()
            else -> refresh()
        }
        // Show/hide 切换不经过 onPause/onResume：被 hide 的页在 Activity 回前台时也会走这里，
        // 只有可见页才需要 1 秒 tick；hidden 页由 onHiddenChanged(false) 接管。
        if (!isHidden) handler.postDelayed(tick, 1000)
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            appGridUi.cancelSettingsLaunch()
            // 页被 hide（切到其它 tab）时 show/hide 路径不触发 onPause：停掉 tick、Wi‑Fi
            // 扫描监听与应用安装监听，避免隐藏页仍每秒刷新、仍每 10 秒请求一次系统扫描。
            handler.removeCallbacks(tick)
            connectionTabs.stopWifiWatchers()
            stopAppInstallWatcher()
        } else if (isResumed) {
            // removeCallbacks 先于 post，保证 show 来回切换不会叠出多个 tick。
            handler.removeCallbacks(tick)
            startAppInstallWatcher()
            refresh()
            handler.postDelayed(tick, 1000)
            connectionTabs.restartAttachedWifiWatchers()
        }
    }

    private fun connectionSnapshot(): String = listOf(
        currentTab,
        host.isWifiEnabled().toString(),
        host.isCarHotspotEnabled().toString(),
        host.currentWifiSsid(),
        host.isCarPlayActive().toString(),
        host.isCarPlayConnecting().toString(),
    ).joinToString("|")

    override fun onPause() {
        appGridUi.cancelSettingsLaunch()
        handler.removeCallbacks(tick)
        // P1 leak兜底：onPause/onDestroyView 路径不经过 onHiddenChanged(true)，广播接收器
        // 不会注销。stopWifiWatchers 幂等（每个 watcher.stop() 有 started 守卫 + runCatching）。
        connectionTabs.stopWifiWatchers()
        stopAppInstallWatcher()
        super.onPause()
    }

    override fun onDestroyView() {
        appGridUi.release()
        connectionTabs.releaseJoin()
        // Fragment 视图销毁时也要停掉扫描监听，避免 ViewModel/视图销毁后 receiver 仍存活。
        connectionTabs.stopWifiWatchers()
        stopAppInstallWatcher()
        super.onDestroyView()
    }

    /** 车机应用安装 / 卸载 / 更新监听：仅在页面可见时挂载。start 幂等。 */
    private fun startAppInstallWatcher() {
        val activity = activity ?: return
        val watcher = appInstallWatcher ?: AppInstallWatcher(
            activity.applicationContext,
            onPackageChanged = { appGridUi.refreshAfterPackageChange() },
        ).also { appInstallWatcher = it }
        watcher.start()
    }

    /** 停掉应用安装监听；stop 幂等，重复调用安全。 */
    private fun stopAppInstallWatcher() {
        appInstallWatcher?.stop()
    }


    /** Show the live connected device on startup (even before a phone was saved), else the picker hint. */
    private fun bluetoothDeviceLabel(): String =
        host.connectedBluetoothDeviceName().ifBlank { host.chooseIphoneTitle() }

    /** 左侧连接舱：主操作在上、连接方式与详情在下，不再拆成左右两个子面板。 */
    private fun buildModeCard(ctx: android.content.Context): View {
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
            background = HudPanelDrawable(ctx)
            setPadding(
                LayoutMetrics.cardPadH(ctx), LayoutMetrics.cardPadV(ctx),
                LayoutMetrics.cardPadH(ctx), LayoutMetrics.cardPadV(ctx),
            )
        }
        val heroGap = LayoutMetrics.heroGap(ctx)
        val heroPane = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val orbSize = LayoutMetrics.connectOrbSize(ctx)
        heroBtn = ConnectOrb(ctx).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener {
                when {
                    host.isCarPlayActive() -> host.openProjection()
                    host.isCarPlayConnecting() -> host.cancelConnectAttempt()
                    else -> host.connect(true)
                }
            }
        }
        heroPane.addView(heroBtn, LinearLayout.LayoutParams(orbSize, orbSize).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        val btView = label(
            ctx,
            ctx.getString(R.string.home_loading),
            LayoutMetrics.heroMainSize(ctx),
            GlassColors.TEXT_PRIMARY,
            bold = true,
        ).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }.also { bluetoothDeviceText = it }
        heroPane.addView(btView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = heroGap })
        heroMain = label(
            ctx,
            ctx.getString(R.string.home_tap_to_connect),
            LayoutMetrics.heroSubSize(ctx),
            GlassColors.TEXT_MUTED,
        ).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            minimumHeight = dp(ShellSpacing.DOUBLE_EXTRA_LARGE)
        }
        heroPane.addView(heroMain, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(ShellSpacing.SMALL) })
        heroPane.addView(
            GlassSettingsRows.ghostButton(
                ctx,
                ctx.getString(R.string.home_choose_device),
                cornerRadiusDp = ShellShape.SMALL,
            ) { host.choosePhone() },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = heroGap },
        )
        flowView = ConnectFlowView(ctx).apply { visibility = View.GONE }
        heroPane.addView(flowView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = heroGap })

        val modePane = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
        }
        val modeRadius = LayoutMetrics.modeTabRadiusDp(ctx)
        val modeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = true
            clipToPadding = true
            minimumHeight = LayoutMetrics.modeTabMinH(ctx)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(GlassColors.CHIP_IDLE_FILL)
                cornerRadius = dp(modeRadius).toFloat()
            }
        }
        val modeKeys = listOf("direct", "hotspot", "lan")
        val modeLabels = listOf(
            ctx.getString(R.string.home_mode_wifi_direct),
            ctx.getString(R.string.home_mode_car_hotspot),
            ctx.getString(R.string.home_mode_lan),
        )
        val tabInset = dp(ShellSpacing.EXTRA_SMALL)
        modeKeys.forEachIndexed { index, key ->
            val tab = modeTab(ctx, modeLabels[index]) { switchTab(key) }
            tabButtons[key] = tab
            modeRow.addView(tab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(tabInset, tabInset, tabInset, tabInset)
            })
        }
        modePane.addView(modeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LayoutMetrics.modeTabMinH(ctx)).apply {
            bottomMargin = heroGap
        })

        tabContent = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
        }
        val tabScroll = ScrollView(ctx).apply {
            clipChildren = true
            clipToPadding = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(tabContent, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        // Weight + height 0 so the scroll area shrinks and the disconnect row stays pinned
        // at the bottom of the card (WRAP_CONTENT used to push it below the clip edge).
        modePane.addView(tabScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))

        disconnectDivider = divider(ctx)
        disconnectDivider.visibility = View.GONE
        modePane.addView(disconnectDivider)

        disconnectBtn = glassButton(ctx, ctx.getString(R.string.home_disconnect), false) { host.disconnectSession() }
        disconnectBtn.visibility = View.GONE
        modePane.addView(disconnectBtn, lpFull(ctx, LayoutMetrics.disconnectBtnH(ctx)))

        content.addView(heroPane, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        content.addView(SpindleDivider(ctx), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            heroGap,
        ))
        content.addView(modePane, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f,
        ))

        val startTab = when (AirPlayPersistence.loadWirelessHotspotMode(requireContext())) {
            WirelessHotspotMode.MANUAL -> "hotspot"
            WirelessHotspotMode.EXISTING_WIFI -> "lan"
            else -> "direct"
        }
        doSwitchTab(startTab, autoEnable = false)
        return content
    }

    /** Connection mode segmented control using the selected container role. */
    private fun modeTab(ctx: android.content.Context, text: String, click: () -> Unit): View {
        val label = TextView(ctx).apply {
            this.text = text
            textSize = LayoutMetrics.modeTabTextSize(ctx)
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(GlassColors.NAV_UNSELECTED)
            includeFontPadding = false
            val pv = LayoutMetrics.modeTabPadV(ctx)
            setPadding(dp(ShellSpacing.EXTRA_SMALL), pv, dp(ShellSpacing.EXTRA_SMALL), pv)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = LayoutMetrics.modeTabMinH(ctx)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
            val visual = ModeTabVisual(label, on = false)
            fun render(target: View, focused: Boolean) {
                target.background = if (focused) modeTabFocusedBg(ctx, visual.on) else modeTabBg(ctx, visual.on)
            }
            render(this, false)
            setOnFocusChangeListener { v, focused -> render(v, focused) }
            addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            tag = visual
        }
    }

    /** 焦点态：同选中/未选中形状，描边加粗为 2dp 系统蓝。 */
    private fun modeTabFocusedBg(
        ctx: android.content.Context,
        on: Boolean,
    ): android.graphics.drawable.GradientDrawable = modeTabBg(ctx, on).apply {
        setStroke(dp(ShellStroke.FOCUS), GlassColors.ACCENT)
    }

    private fun modeTabBg(
        ctx: android.content.Context,
        on: Boolean,
    ): android.graphics.drawable.GradientDrawable {
        val r = dp(LayoutMetrics.modeTabRadiusDp(ctx)).toFloat()
        return if (on) {
            android.graphics.drawable.GradientDrawable().apply {
                setColor(GlassColors.NAV_SELECTED)
                setCornerRadius(r)
            }
        } else {
            android.graphics.drawable.GradientDrawable().apply {
                setColor(GlassColors.TRANSPARENT)
                setCornerRadius(r)
            }
        }
    }

    private fun switchTab(tab: String) {
        if (tab == currentTab) return
        // Live session: switching radio without teardown leaves a zombie play icon → black Host.
        val ctx = requireContext()
        val proceed = {
            if (host.hasCarPlaySession() || host.isCarPlayActive()) {
                host.disconnectSession()
            }
            doSwitchTab(tab)
        }
        if (host.hasCarPlaySession() || host.isCarPlayActive()) {
            DiPlayDialog.showConfirm(
                ctx, ctx.getString(R.string.home_switch_mode_title),
                ctx.getString(R.string.home_switch_mode_message),
                ctx.getString(R.string.home_switch), ctx.getString(R.string.cancel), danger = false, onConfirm = proceed,
            )
        } else {
            proceed()
        }
    }

    private fun doSwitchTab(tab: String, autoEnable: Boolean = true) {
        if (autoEnable) host.preparation.cancel()
        currentTab = tab
        val ctx = requireContext()
        ShellNetworkActions.saveHomeConnectionTab(ctx, tab)
        rebuildTab(tab)
        if (autoEnable) {
            ShellNetworkActions.prepareHomeConnectionRadio(
                ctx,
                tab,
                enableWifi = { host.enableWifi() },
                onReady = { view?.post { refresh() } },
            )
        }
    }

    /** Rebuild only the tab UI (selection highlight + content) without saving or auto-enabling. */
    private fun rebuildTab(tab: String) {
        val ctx = requireContext()
        tabButtons.forEach { (key, btn) ->
            val active = key == tab
            @Suppress("UNCHECKED_CAST")
            val visual = btn.tag as? ModeTabVisual ?: return@forEach
            visual.on = active
            visual.label.setTextColor(
                if (active) GlassColors.NAV_SELECTED_CONTAINER_TEXT else GlassColors.NAV_UNSELECTED,
            )
            btn.background = if (btn.isFocused) modeTabFocusedBg(ctx, active) else modeTabBg(ctx, active)
        }
        tabContent.removeAllViews()
        tabContent.addView(connectionTabs.build(ctx, tab))
    }

    /** Host 取消/失败/断开后立刻刷新（不必等 1s tick）。 */
    fun refreshFromHost() {
        if (!isAdded || !::heroMain.isInitialized) return
        val snap = connectionSnapshot()
        if (wifiListLive || snap == tabSnapshot) refreshChrome() else refresh()
    }

    private fun refreshChrome() {
        val ctx = requireContext()
        val active = host.isCarPlayActive()
        val connecting = !active && host.isCarPlayConnecting()
        when {
            active -> {
                heroBtn.connected = true
                heroBtn.progress = 1f
                heroBtn.setSpinning(false)
                flowView.showIdle()
                flowView.visibility = View.GONE
                heroMain.text = ctx.getString(R.string.open_carplay)
                heroMain.setTextColor(GlassColors.SUCCESS)
                heroMain.visibility = View.VISIBLE
            }
            connecting -> {
                val stage = host.connectStageLabel().ifBlank { ctx.getString(R.string.connecting_to_your_iphone) }
                val step = ConnectFlow.indexOf(stage) { ctx.getString(it) }
                heroBtn.connected = false
                heroBtn.setSpinning(true)
                if (step >= 0) heroBtn.progress = (step + 1f) / ConnectFlow.COUNT
                flowView.visibility = View.VISIBLE
                flowView.showStage(step)
                heroMain.text = stage
                heroMain.setTextColor(GlassColors.ACCENT)
                heroMain.visibility = View.VISIBLE
            }
            else -> {
                heroBtn.connected = false
                heroBtn.progress = 0f
                heroBtn.setSpinning(false)
                flowView.showIdle()
                flowView.visibility = View.GONE
                heroMain.text = ctx.getString(R.string.home_tap_to_connect)
                heroMain.setTextColor(GlassColors.TEXT_MUTED)
                heroMain.visibility = View.VISIBLE
            }
        }
        bluetoothDeviceText?.text = bluetoothDeviceLabel()
        // 连接中底部按钮即原来弹窗里的取消；已连接才是断开。
        val showDisconnect = if (active || connecting) View.VISIBLE else View.GONE
        disconnectBtn.visibility = showDisconnect
        disconnectBtn.text = ctx.getString(if (connecting) R.string.cancel else R.string.home_disconnect)
        heroBtn.contentDescription = ctx.getString(
            when {
                active -> R.string.open_carplay
                connecting -> R.string.home_connecting
                else -> R.string.home_connect_carplay
            },
        )
        if (::disconnectDivider.isInitialized) disconnectDivider.visibility = showDisconnect
    }

    /** 连接钮放大时给五步说明和当前阶段句留出高度，避免被下半区盖住。上下权重不动。 */
    private fun fitConnectOrb(top: View) {
        if (!isAdded || top.width <= 0 || top.height <= 0 || !::heroBtn.isInitialized) return
        val ctx = top.context
        fun px(v: Int) = GlassColors.dp(ctx, v)
        val showingFlow = flowView.visibility != View.GONE
        val pinned = if (showingFlow) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.CENTER
        if (top is LinearLayout) setLinearGravity(top, pinned)
        val gap = LayoutMetrics.heroGap(ctx)
        val flowH = if (!showingFlow) 0 else flowView.height.coerceAtLeast(LayoutMetrics.connectFlowH(ctx))
        val heroH = if (heroMain.visibility == View.GONE) 0 else heroMain.height.coerceAtLeast(heroMain.minimumHeight)
        val reserve = heroH + flowH + gap * 3
        val available = (top.height - reserve).coerceAtLeast(0)
        val floor = if (available >= px(36)) px(36) else available
        val side = minOf(top.width, available).coerceAtLeast(floor)
        val lp = heroBtn.layoutParams as? LinearLayout.LayoutParams ?: return
        if (lp.width == side && lp.height == side) return
        lp.width = side
        lp.height = side
        heroBtn.layoutParams = lp
    }

    /**
     * The CS75 head-unit ROM (Freescale S401AUTO, API 19) ships a cut-down android.widget.LinearLayout
     * that has no getGravity()/setGravity() -> java.lang.NoSuchMethodError at runtime (seen on a
     * production crash: FragmentHome.fitConnectOrb:499). Read/write the backing mGravity field via
     * reflection instead, and never touch the missing accessors. Idempotent: re-applying the same
     * value is a no-op so it does not churn layout.
     */
    private fun setLinearGravity(l: LinearLayout, pinned: Int) {
        val field = runCatching {
            LinearLayout::class.java.getDeclaredField("mGravity").apply { isAccessible = true }
        }.getOrNull()
        val current = field?.let { runCatching { it.getInt(l) }.getOrNull() }
        LinearLayoutGravity.apply(
            current = if (field != null) current else null,
            target = pinned,
            writeField = { value -> field?.setInt(l, value) },
            requestLayout = { l.requestLayout() },
            setGravity = { value ->
                // setGravity exists on API 19. Never read the gravity property: that calls
                // getGravity(), which this head unit does not have.
                try {
                    l.setGravity(value)
                } catch (ignore: Throwable) {
                    AppLog.w("FragmentHome", "setLinearGravity failed: ${ignore.javaClass.simpleName}: ${ignore.message}")
                }
            },
        )
    }

    private fun refresh() {
        refreshChrome()
        rebuildTab(currentTab)
        if (isAdded) tabSnapshot = connectionSnapshot()
    }

    // ---- glass helpers ----
    private fun label(ctx: android.content.Context, text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(ctx).apply {
            this.text = text
            this.textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun space(ctx: android.content.Context, h: Int): View =
        View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    private fun divider(ctx: android.content.Context): View = SpindleDivider(ctx).apply {
        val g = LayoutMetrics.dividerGap(ctx)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ShellSpacing.SMALL)).apply {
            topMargin = g
            bottomMargin = g
        }
    }

    private fun lpFull(ctx: android.content.Context, h: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)

    // NU-04：cap / ghostButton / rowWrap 已抽到 [GlassSettingsRows]（ghostButton 圆角参数化 14/12）。

    private fun glassButton(ctx: android.content.Context, text: String, primary: Boolean, click: () -> Unit): Button =
        Button(ctx).apply {
            this.text = text
            textSize = LayoutMetrics.ghostTextSize(ctx)
            setTextColor(if (primary) GlassColors.NAV_SELECTED_TEXT else GlassColors.BTN_SECONDARY_TEXT)
            setBackgroundResource(if (primary) GlassColors.btnPrimary() else GlassColors.btnSecondary())
            gravity = Gravity.CENTER
            val h = LayoutMetrics.disconnectBtnH(ctx)
            minHeight = h
            minimumHeight = h
            setPadding(LayoutMetrics.ghostPadH(ctx), LayoutMetrics.ghostPadV(ctx), LayoutMetrics.ghostPadH(ctx), LayoutMetrics.ghostPadV(ctx))
            setOnClickListener { click() }
            FocusSupport.attachStrokeOverlay(this, cornerRadiusDp = ShellShape.SMALL)
        }

    /** 连接方式分段项的可视状态：label、形状、是否选中。tag 持有者。 */
    private class ModeTabVisual(val label: TextView, var on: Boolean)
}
