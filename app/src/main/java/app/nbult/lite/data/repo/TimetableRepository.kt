package app.nbult.lite.data.repo

import app.nbult.lite.data.SettingsStore
import app.nbult.lite.data.db.AppDatabase
import app.nbult.lite.data.db.Course
import app.nbult.lite.data.db.CourseSlot
import app.nbult.lite.data.db.PeriodTime
import app.nbult.lite.data.db.SlotOverride
import app.nbult.lite.data.db.Term
import app.nbult.lite.domain.TimetableEntry
import app.nbult.lite.domain.WeekMask
import app.nbult.lite.parser.ParseResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalCoroutinesApi::class)
class TimetableRepository(
    private val database: AppDatabase,
    private val settings: SettingsStore,
    /**
     * 当前学校 id。
     *
     * 用 lambda 而不是构造时取值：切校后容器不重建，仓库若把 id 固化成字段，
     * 切回宁大时仍会拿湘潭的 id 去查。默认 `nbu` 仅为单测方便。
     */
    private val schoolId: () -> String = { "nbu" }
) {

    private val dao = database.timetableDao()

    /**
     * 周展开缓存。
     *
     * 内存库（单测）没有文件路径，此时**不建缓存**而不是崩：`writableDatabase.path` 是 String?，
     * 直接 `File(path).parentFile` 在无路径时会拼出错误目录。
     */
    private val expansionCache: WeekExpansionCache? by lazy {
        val path = database.openHelper.writableDatabase.path ?: return@lazy null
        WeekExpansionCache(java.io.File(java.io.File(path).parentFile, "week-expansion-v1.cache"))
    }

    fun clearExpansionCache() = expansionCache?.clear()

    suspend fun expandedWeeks(snapshot: Snapshot): List<List<TimetableEntry>> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            expansionCache?.get(snapshot.term, snapshot.entries, snapshot.overrides)
                ?: run {
                    // 内存库（单测）没有文件路径，就不走缓存：逐周现算，语义与缓存一致
                    val weeks = (snapshot.term?.totalWeeks ?: 20).coerceAtLeast(1)
                    (1..weeks).map { w ->
                        app.nbult.lite.domain.ScheduleService.weekEntries(
                            snapshot.entries, w, snapshot.overrides
                        )
                    }
                }
        }

    data class Snapshot(
        val term: Term?,
        val entries: List<TimetableEntry>,
        val periods: List<PeriodTime>,
        val overrides: List<SlotOverride> = emptyList()
    )

    fun observeSnapshot(): Flow<Snapshot> =
        combine(
            dao.observeCurrentTerm(schoolId()),
            dao.observePeriods(),
            dao.observeOverrides(schoolId())
        ) { term, periods, overrides -> Triple(term, periods, overrides) }
            .flatMapLatest { (term, periods, overrides) ->
                if (term == null) {
                    flowOf(Snapshot(null, emptyList(), periods, overrides))
                } else {
                    combine(dao.observeCourses(term.id), dao.observeSlots(term.id)) { courses, slots ->
                        val byId = courses.associateBy { it.id }
                        val entries = slots.mapNotNull { slot ->
                            byId[slot.courseId]?.let { TimetableEntry(slot, it) }
                        }
                        Snapshot(term, entries, periods, overrides)
                    }
                }
            }

    /**
     * 写入某节课在指定周次的覆盖。
     *
     * 先清掉与该区间相交的旧覆盖，避免"停课"与"调课"叠加成两条互相打架的记录。
     */
    /**
     * 写入一条覆盖，并处理与同一条排课既有覆盖的重叠。
     *
     * 以前是「周区间有交集就整条删掉」——在区间模型下这没错，因为新记录总会盖住整段重叠。
     * 换成位图后不能这么干：新记录可能只占旧记录里的**某几周**，
     * 整条删会把用户在其他周设的停课/调课一起抹掉。
     * 所以重叠部分按位减掉，只保留剩余周次；减空了才删记录。
     */
    suspend fun setOverride(override: SlotOverride) {
        val existing = dao.overridesOfSlot(override.slotId)
        existing.forEach { old ->
            val overlap = old.weekMask and override.weekMask
            if (overlap == 0) return@forEach
            val remain = old.weekMask and override.weekMask.inv()
            if (remain == 0) {
                dao.deleteOverrideById(old.id)
            } else {
                dao.updateOverrideMask(old.id, remain)
            }
        }
        dao.insertOverride(override)
    }

    suspend fun clearOverrides(slotId: Long) = dao.deleteOverridesOfSlot(slotId)

    suspend fun clearOverride(overrideId: Long) = dao.deleteOverrideById(overrideId)

    suspend fun importResult(
        parsed: ParseResult,
        termName: String,
        startEpochDay: Long,
        totalWeeks: Int,
        replace: Boolean = true
    ): Int {
        database.ensureDefaultPeriods()
        val termId = ensureTerm(termName, startEpochDay, totalWeeks)

        if (replace) {
            dao.deleteSlots(termId)
            dao.deleteCourses(termId)
        }

        val grouped = parsed.slots.groupBy { it.name }
        var inserted = 0

        grouped.forEach { (name, slots) ->
            val first = slots.first()
            val courseId = dao.insertCourse(
                Course(
                    termId = termId,
                    name = name,
                    teacher = first.teacher,
                    colorSeed = name.hashCode() and 0x7fffffff,
                    // 课程也记下归属学校：将来按校统计/清理时不必再回表 join
                    schoolId = schoolId(),
                    // 课程性质：能抽到就存下来，「公选课」开关据此自动打勾
                    category = slots.firstOrNull { it.category.isNotBlank() }?.category.orEmpty()
                )
            )
            val rows = slots.map { slot ->
                CourseSlot(
                    courseId = courseId,
                    termId = termId,
                    dayOfWeek = slot.dayOfWeek,
                    startSection = slot.startSection,
                    endSection = slot.endSection,
                    weekMask = if (slot.weekMask == 0) WeekMask.range(1, 16) else slot.weekMask,
                    room = slot.room
                )
            }
            dao.insertSlots(rows)
            inserted += rows.size
        }
        return inserted
    }

    suspend fun ensureTerm(name: String, startEpochDay: Long, totalWeeks: Int): Long {
        val existing = dao.currentTerm(schoolId())
        if (existing != null) {
            if (existing.startEpochDay != startEpochDay || existing.totalWeeks != totalWeeks) {
                dao.updateTerm(existing.copy(startEpochDay = startEpochDay, totalWeeks = totalWeeks))
            }
            return existing.id
        }
        // 只清本校：别的学校的学期该继续是"当前"，切回去才能直接看到
        dao.clearCurrentFlag(schoolId())
        return dao.insertTerm(
            Term(
                name = name,
                startEpochDay = startEpochDay,
                totalWeeks = totalWeeks,
                isCurrent = true,
                schoolId = schoolId()
            )
        )
    }

    suspend fun updateTerm(term: Term) = dao.updateTerm(term)

    suspend fun setPublicCourseOverride(courseId: Long, value: Boolean?) =
        dao.setPublicCourseOverride(courseId, value)

    suspend fun currentTerm(): Term? = dao.currentTerm(schoolId())

    /** 一条课表记录都没有。空课表时不必加载校历，也不必显示点名入口。 */
    suspend fun hasAnySlot(): Boolean = dao.countSlots(schoolId()) > 0

    suspend fun addCourse(
        termId: Long,
        name: String,
        teacher: String,
        room: String,
        dayOfWeek: Int,
        startSection: Int,
        endSection: Int,
        weekMask: Int
    ): Long {
        val courseId = dao.insertCourse(
            Course(
                termId = termId,
                name = name,
                teacher = teacher,
                colorSeed = name.hashCode() and 0x7fffffff,
                schoolId = schoolId()
            )
        )
        dao.insertSlot(
            CourseSlot(
                courseId = courseId,
                termId = termId,
                dayOfWeek = dayOfWeek,
                startSection = startSection,
                endSection = endSection,
                weekMask = if (weekMask == 0) WeekMask.range(1, 16) else weekMask,
                room = room
            )
        )
        return courseId
    }

    suspend fun slotById(id: Long): CourseSlot? = dao.slotById(id)

    suspend fun updateSlot(slot: CourseSlot) = dao.updateSlot(slot)

    suspend fun deleteSlot(slot: CourseSlot) = dao.deleteSlot(slot)

    suspend fun deleteCourse(courseId: Long) {
        dao.deleteSlotsOfCourse(courseId)
        dao.courseById(courseId)?.let { dao.deleteCourse(it) }
    }

    suspend fun updateCourse(course: Course) = dao.updateCourse(course)

    suspend fun applyPeriodPreset(periods: List<Pair<String, String>>) {
        // 先清掉超出新节数的旧行：湘潭 11 节、宁大 12 节，只 upsert 不清尾巴的话
        // 库里会留下 20:30-22:00 这种「上一所学校」的末节（0.38.4 真机发现）
        dao.deletePeriodsAbove(periods.size)
        dao.upsertPeriods(
            periods.mapIndexed { index, pair ->
                PeriodTime(idx = index + 1, startTime = pair.first, endTime = pair.second)
            }
        )
    }

    suspend fun clearAll() {
        val term = dao.currentTerm(schoolId()) ?: return
        dao.clearOverridesOfSchool(schoolId())
        dao.deleteSlots(term.id)
        dao.deleteCourses(term.id)
    }

    suspend fun slotCount(): Int = dao.slotCount(schoolId())
}
