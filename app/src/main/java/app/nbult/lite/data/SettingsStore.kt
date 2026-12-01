package app.nbult.lite.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "nbu_lite_settings")

class SettingsStore(private val context: Context) {

    private val keyLastNewsRefresh = longPreferencesKey("last_news_refresh")
    private val keyTimeOffset = longPreferencesKey("time_offset_millis")
    private val keyLastTimeSync = longPreferencesKey("last_time_sync")
    private val keyCampus = stringPreferencesKey("campus_preset")
    private val keyAutoTermStart = longPreferencesKey("auto_term_start")
    private val keyAutoTermSource = stringPreferencesKey("auto_term_source")
    private val keyTermManual = booleanPreferencesKey("term_manual")
    private val keyMotionBlur = booleanPreferencesKey("motion_blur")
    private val keyClassReminder = booleanPreferencesKey("class_reminder")
    private val keyReminderLead = intPreferencesKey("reminder_lead_minutes")
    private val keyReminderLeadSecond = intPreferencesKey("reminder_lead_second_minutes")
    private val keyReminderSecond = booleanPreferencesKey("reminder_second_enabled")
    private val keyClassLive = booleanPreferencesKey("class_live")
    private val keyTodayShowInactive = booleanPreferencesKey("today_show_inactive")
    private val keyTodayExpanded = booleanPreferencesKey("today_expanded")
    private val keySundayFirst = booleanPreferencesKey("sunday_first")
    private val keyTimetableFull = booleanPreferencesKey("timetable_full")
    private val keyThemeColor = stringPreferencesKey("theme_color")
    private val keyDarkMode = stringPreferencesKey("dark_mode")
    private val keyBackdrop = stringPreferencesKey("backdrop")
    /** 课表编辑的触发方式：tap / long_press。 */
    private val keyEditGesture = stringPreferencesKey("timetable_edit_gesture")

    // 更新提醒。这几个值只用于「要不要亮红点 / 要不要弹窗」，
    // 不能拿去替代真实的版本比对 —— 真正的判断永远以 BuildConfig.VERSION_CODE 为准
    private val keyUpdateCheckedAt = longPreferencesKey("update_checked_at")
    private val keyUpdateLatestCode = longPreferencesKey("update_latest_code")
    private val keyUpdateLatestName = stringPreferencesKey("update_latest_name")
    private val keyUpdateDismissed = longPreferencesKey("update_dismissed_code")

    // 「要装但还没装」：版本号与说明。与下载结果无关，装成功之后靠版本号对上再弹一次。
    private val keyPendingAppCode = longPreferencesKey("update_pending_code")
    private val keyPendingAppNotes = stringPreferencesKey("update_pending_notes")

    // 清单里另外三个字段也要落盘：否则「发现新版本」只在内存里，
    // 用户点一下会去重新检查（有 6 小时节流），看起来像"点了没反应"
    private val keyPendingAppUrl = stringPreferencesKey("update_pending_url")
    private val keyPendingAppSha = stringPreferencesKey("update_pending_sha")
    private val keyPendingAppSize = longPreferencesKey("update_pending_size")

    /** 是否在启动检查到新版本时弹窗。只管自动弹窗，手动检查不受影响。 */
    private val keyUpdatePopup = booleanPreferencesKey("update_popup_enabled")
    // 资源包：用户已确认看到的版本 / 发现但还没生效的版本
    private val keyPackAck = longPreferencesKey("pack_ack_version")
    /** 已读公告 id 集合。按 id 记，包升版但 id 不变时不重复提醒。 */
    private val keyAnnouncementSeen =
        androidx.datastore.preferences.core.stringSetPreferencesKey("announcement_seen")
    private val keyPackPending = longPreferencesKey("pack_pending_version")

    val lastNewsRefresh: Flow<Long> =
        context.settingsDataStore.data.map { it[keyLastNewsRefresh] ?: 0L }

    val timeOffset: Flow<Long> =
        context.settingsDataStore.data.map { it[keyTimeOffset] ?: 0L }

    val lastTimeSync: Flow<Long> =
        context.settingsDataStore.data.map { it[keyLastTimeSync] ?: 0L }

    val autoTermStart: Flow<Long> =
        context.settingsDataStore.data.map { it[keyAutoTermStart] ?: 0L }

    val autoTermSource: Flow<String> =
        context.settingsDataStore.data.map { it[keyAutoTermSource] ?: "" }

    val termManual: Flow<Boolean> =
        context.settingsDataStore.data.map { it[keyTermManual] ?: false }

    val campusPreset: Flow<String> =
        context.settingsDataStore.data.map { it[keyCampus] ?: "main" }

    /** 主题色 id，见 `theme/Appearance.kt` 的 SeedColor。 */
    val themeColor: Flow<String> =
        context.settingsDataStore.data.map { it[keyThemeColor] ?: "blue" }

    /** 深浅模式：system / light / dark。 */
    val darkMode: Flow<String> =
        context.settingsDataStore.data.map { it[keyDarkMode] ?: "system" }

    /** 背景 id，见 `background/AppBackdrop.kt` 的 Backdrop。 */
    val backdrop: Flow<String> =
        context.settingsDataStore.data.map { it[keyBackdrop] ?: "plain" }

    /** 课表编辑触发方式；默认点击 —— 长按在周视图里没有任何视觉提示，发现不了。 */
    val editGesture: Flow<String> =
        context.settingsDataStore.data.map { it[keyEditGesture] ?: "tap" }

    /**
     * 进程内记住"上一次读到的值"。
     *
     * DataStore 没有同步读取接口，页面首次组合时只能先给一个 initialValue；
     * 之前固定给 false，导致「开关每次进页面都自己从关滑到开」。
     * 用这个缓存当 initialValue，只要本进程读过一次就不会再闪。
     */
    @Volatile
    var lastKnownMotionBlur: Boolean = false
        private set

    /** 精致动效（切页淡入缩放）：默认关闭，优先保证高刷屏流畅度。 */
    val motionBlur: Flow<Boolean> =
        context.settingsDataStore.data
            .map { it[keyMotionBlur] ?: false }
            .onEach { lastKnownMotionBlur = it }

    suspend fun setMotionBlur(enabled: Boolean) {
        context.settingsDataStore.edit { it[keyMotionBlur] = enabled }
    }

    /** 上课提醒总开关。默认关：开启要连过通知权限与精确闹钟两道，默认开等于首启就弹窗。 */
    @Volatile
    var lastKnownClassReminder: Boolean = false
        private set

    val classReminder: Flow<Boolean> =
        context.settingsDataStore.data
            .map { it[keyClassReminder] ?: false }
            .onEach { lastKnownClassReminder = it }

    /**
     * 课前第一档提醒的提前分钟数（5–60，默认 30）。
     *
     * 第二档**不再由它推算**：以前是"取一半"，自定义之后就说不通了（设 60 变成 30 纯噪音），
     * 现在两档各存各的值。
     */
    val reminderLeadMinutes: Flow<Int> =
        context.settingsDataStore.data.map {
            (it[keyReminderLead] ?: app.nbult.lite.domain.ReminderPlanner.DEFAULT_LEAD_MINUTES)
                .coerceIn(5, 60)
        }

    suspend fun setReminderLeadMinutes(minutes: Int) {
        context.settingsDataStore.edit { it[keyReminderLead] = minutes.coerceIn(5, 60) }
    }

    /** 第二档的提前分钟数（默认 15）。 */
    val reminderLeadSecondMinutes: Flow<Int> =
        context.settingsDataStore.data.map {
            (it[keyReminderLeadSecond] ?: app.nbult.lite.domain.ReminderPlanner.DEFAULT_SECOND_MINUTES)
                .coerceIn(5, 60)
        }

    suspend fun setReminderLeadSecondMinutes(minutes: Int) {
        context.settingsDataStore.edit { it[keyReminderLeadSecond] = minutes.coerceIn(5, 60) }
    }

    /** 是否再提醒一次。关掉就只排第一档 —— 「只提醒一次」就是这个开关。 */
    val reminderSecondEnabled: Flow<Boolean> =
        context.settingsDataStore.data.map { it[keyReminderSecond] ?: true }

    suspend fun setReminderSecondEnabled(on: Boolean) {
        context.settingsDataStore.edit { it[keyReminderSecond] = on }
    }

    suspend fun setClassReminder(enabled: Boolean) {
        context.settingsDataStore.edit { it[keyClassReminder] = enabled }
    }

    /** 上课中是否常驻一条倒计时通知。默认**关**：常驻通知占地方，得用户自己点头。 */
    @Volatile
    var lastKnownClassLive: Boolean = false
        private set

    val classLive: Flow<Boolean> =
        context.settingsDataStore.data
            .map { it[keyClassLive] ?: false }
            .onEach { lastKnownClassLive = it }

    suspend fun setClassLive(enabled: Boolean) {
        context.settingsDataStore.edit { it[keyClassLive] = enabled }
    }

    /**
     * 置顶卡是否同时列出「停课」和「已调走」的块。
     *
     * 必须落 DataStore 而不是 `rememberSaveable` —— 后者在"彻底杀进程后重开"时会复位，
     * 而这个开关表达的是用户偏好，不是界面瞬时状态。
     */
    val showInactiveInToday: Flow<Boolean> =
        context.settingsDataStore.data.map { it[keyTodayShowInactive] ?: false }

    suspend fun setShowInactive(enabled: Boolean) {
        context.settingsDataStore.edit { it[keyTodayShowInactive] = enabled }
    }

    /**
     * 课表布局：true = 显示全部（7 天 + 满节次），false = 显示部分（隐空周末 + 砍尾部空节）。
     *
     * 和 [showInactiveInToday] 一样落 DataStore：这是用户偏好，不是界面瞬时状态，
     * 杀进程重开要能保持。
     */
    val todayExpanded: Flow<Boolean> = context.settingsDataStore.data.map { it[keyTodayExpanded] ?: true }

    suspend fun setTodayExpanded(expanded: Boolean) {
        context.settingsDataStore.edit { it[keyTodayExpanded] = expanded }
    }

    val sundayFirst: Flow<Boolean> = context.settingsDataStore.data.map { it[keySundayFirst] ?: false }

    suspend fun setSundayFirst(enabled: Boolean) {
        context.settingsDataStore.edit { it[keySundayFirst] = enabled }
    }

    val showFullTimetable: Flow<Boolean> =
        context.settingsDataStore.data.map { it[keyTimetableFull] ?: false }

    suspend fun setShowFullTimetable(enabled: Boolean) {
        context.settingsDataStore.edit { it[keyTimetableFull] = enabled }
    }

    /** 清空全部设置，回到默认值（恢复出厂设置时使用）。 */
    /** 上次检查版本的时间。 */
    val updateCheckedAt: Flow<Long> =
        context.settingsDataStore.data.map { it[keyUpdateCheckedAt] ?: 0L }

    /** 远端最新版本号；0 表示还没成功查过。 */
    val updateLatestCode: Flow<Long> =
        context.settingsDataStore.data.map { it[keyUpdateLatestCode] ?: 0L }

    val updateLatestName: Flow<String> =
        context.settingsDataStore.data.map { it[keyUpdateLatestName] ?: "" }

    /** 用户点过「以后再说」的版本，同版本不再弹窗。 */
    val updateDismissedCode: Flow<Long> =
        context.settingsDataStore.data.map { it[keyUpdateDismissed] ?: 0L }

    /** 已查到、还没装上的版本号；0 表示没有待装的版本记录。 */
    val pendingAppCode: Flow<Long> =
        context.settingsDataStore.data.map { it[keyPendingAppCode] ?: 0L }

    /** 待装版本的更新说明。**与下载结果无关**：下载失败、取消安装都不会清掉它。 */
    val pendingAppNotes: Flow<String> =
        context.settingsDataStore.data.map { it[keyPendingAppNotes] ?: "" }

    /** 待装版本的下载地址；空串表示没记录过。 */
    val pendingAppUrl: Flow<String> =
        context.settingsDataStore.data.map { it[keyPendingAppUrl] ?: "" }

    /** 待装版本的 sha256；空串表示没记录过。 */
    val pendingAppSha: Flow<String> =
        context.settingsDataStore.data.map { it[keyPendingAppSha] ?: "" }

    /** 待装版本的字节数；0 表示未知。 */
    val pendingAppSize: Flow<Long> =
        context.settingsDataStore.data.map { it[keyPendingAppSize] ?: 0L }

    /** 启动检查到新版本时是否弹窗；关掉之后仍可在「关于」手动检查。 */
    val updatePopupEnabled: Flow<Boolean> =
        context.settingsDataStore.data.map { it[keyUpdatePopup] ?: true }

    suspend fun setUpdatePopupEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[keyUpdatePopup] = enabled }
    }

    /** 资源包：用户已经看过的版本，红点据此熄灭。 */
    val packAckVersion: Flow<Long> =
        context.settingsDataStore.data.map { it[keyPackAck] ?: 0L }

    /** 资源包：已发现但没生效的版本（例如被最低应用版本挡住）。 */
    val packPendingVersion: Flow<Long> =
        context.settingsDataStore.data.map { it[keyPackPending] ?: 0L }

    suspend fun setUpdateChecked(at: Long, latestCode: Long, latestName: String) {
        context.settingsDataStore.edit {
            it[keyUpdateCheckedAt] = at
            it[keyUpdateLatestCode] = latestCode
            it[keyUpdateLatestName] = latestName
        }
    }

    suspend fun setUpdateDismissed(code: Long) {
        context.settingsDataStore.edit { it[keyUpdateDismissed] = code }
    }

    /**
     * 记下「有个新版本等着装」以及它的说明。
     *
     * 只在拿到非空说明时写入 —— 空说明写进去会弹出一个空壳，比不弹更差。
     */
    suspend fun setPendingApp(
        code: Long,
        notes: String,
        url: String = "",
        sha: String = "",
        size: Long = 0L
    ) {
        if (code <= 0L || notes.isBlank()) return
        context.settingsDataStore.edit {
            it[keyPendingAppCode] = code
            it[keyPendingAppNotes] = notes
            it[keyPendingAppUrl] = url
            it[keyPendingAppSha] = sha
            it[keyPendingAppSize] = size
        }
    }

    /**
     * 展示过「这一版更新了什么」之后清掉待装记录。
     *
     * 不再另存一份 `currentAppNotes`：翻旧版本内容有「更新日志」页，
     * 单独留档只是多一个没人点的入口。
     */
    suspend fun clearPendingApp() {
        context.settingsDataStore.edit {
            it.remove(keyPendingAppCode)
            it.remove(keyPendingAppNotes)
        }
    }

    val announcementSeen: Flow<Set<String>> =
        context.settingsDataStore.data.map { it[keyAnnouncementSeen] ?: emptySet() }

    suspend fun markAnnouncementsSeen(ids: Collection<String>) {
        if (ids.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val merged = (prefs[keyAnnouncementSeen] ?: emptySet()) + ids
            // 只保留最近 200 个，避免无限增长
            prefs[keyAnnouncementSeen] = if (merged.size > 200) {
                merged.toList().takeLast(200).toSet()
            } else {
                merged
            }
        }
    }

    suspend fun setPackAck(version: Long) {
        context.settingsDataStore.edit {
            it[keyPackAck] = version
            it[keyPackPending] = 0L
        }
    }

    suspend fun setPackPending(version: Long) {
        context.settingsDataStore.edit { if (version > 0L) it[keyPackPending] = version }
    }

    suspend fun resetAll() {
        context.settingsDataStore.edit { it.clear() }
    }

    suspend fun setLastNewsRefresh(timestamp: Long) {
        context.settingsDataStore.edit { it[keyLastNewsRefresh] = timestamp }
    }

    suspend fun setTimeOffset(offsetMillis: Long, syncedAt: Long) {
        context.settingsDataStore.edit {
            it[keyTimeOffset] = offsetMillis
            it[keyLastTimeSync] = syncedAt
        }
    }

    suspend fun setAutoTermStart(epochDay: Long, source: String) {
        context.settingsDataStore.edit {
            it[keyAutoTermStart] = epochDay
            it[keyAutoTermSource] = source
            it[keyTermManual] = false
        }
    }

    suspend fun setTermManual(manual: Boolean) {
        context.settingsDataStore.edit { it[keyTermManual] = manual }
    }

    suspend fun setCampusPreset(id: String) {
        context.settingsDataStore.edit { it[keyCampus] = id }
    }

    suspend fun setThemeColor(id: String) {
        context.settingsDataStore.edit { it[keyThemeColor] = id }
    }

    suspend fun setDarkMode(id: String) {
        context.settingsDataStore.edit { it[keyDarkMode] = id }
    }

    suspend fun setBackdrop(id: String) {
        context.settingsDataStore.edit { it[keyBackdrop] = id }
    }

    suspend fun setEditGesture(id: String) {
        context.settingsDataStore.edit { it[keyEditGesture] = id }
    }
}
