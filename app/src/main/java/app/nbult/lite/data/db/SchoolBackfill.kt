package app.nbult.lite.data.db

import android.content.Context
import app.nbult.lite.school.SchoolPreference
import app.nbult.lite.util.AppLog

/**
 * 0.40.1 的一次性数据归属修正。
 *
 * 0.40.0 及以前切校不隔离，所有学期都按建表默认值写成 `schoolId = 'nbu'`。
 * 升级后查询开始按校过滤，外校用户会看到"课表空了"——数据还在，只是归属错了。
 *
 * 判定刻意收得很窄：**只有"库里全是 nbu、而用户当前学校不是 nbu"才动手**。
 * 这几乎只可能是外校用户的历史数据；真正的宁大用户、以及已在多校间导过课表的用户都不碰。
 * 宁可少修，不可错改 —— 把别人的课表改到错误的学校名下，比空着更难恢复。
 */
internal object SchoolBackfill {

    private const val PREFS = "school_backfill"
    private const val KEY_DONE = "v1_done"

    /**
     * 纯判定：返回应该改写成的目标学校；不需要改则 null。
     *
     * @param currentSchoolId 用户当前所在学校
     * @param termSchools 库里所有学期去重后的 schoolId
     */
    internal fun targetSchool(currentSchoolId: String, termSchools: List<String>): String? {
        if (currentSchoolId.isBlank()) return null
        if (currentSchoolId == SchoolPreference.DEFAULT_ID) return null
        if (termSchools.isEmpty()) return null
        return if (termSchools.all { it == SchoolPreference.DEFAULT_ID }) currentSchoolId else null
    }

    suspend fun runIfNeeded(context: Context, dao: TimetableDao, currentSchoolId: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONE, false)) return

        val schools = runCatching { dao.distinctTermSchools() }.getOrElse { return }
        val target = targetSchool(currentSchoolId, schools)

        if (target != null) {
            val moved = runCatching {
                dao.reassignTerms(SchoolPreference.DEFAULT_ID, target)
                dao.reassignCourses(SchoolPreference.DEFAULT_ID, target)
            }
            if (moved.isFailure) {
                // 不写"已完成"：下次启动再试，别把一次 IO 失败变成永久不修
                AppLog.log("School", "历史课表归属修正失败，下次启动重试：${moved.exceptionOrNull()?.message}")
                return
            }
            AppLog.log("School", "历史课表归属修正：nbu → $target")
        }

        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }
}
