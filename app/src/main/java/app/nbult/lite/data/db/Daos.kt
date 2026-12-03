package app.nbult.lite.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TimetableDao {

    /** 只认本校的当前学期：跨校混排就是"切了学校课表没变"的根源。 */
    @Query("SELECT * FROM term WHERE isCurrent = 1 AND schoolId = :schoolId LIMIT 1")
    fun observeCurrentTerm(schoolId: String): Flow<Term?>

    @Query("SELECT * FROM term WHERE isCurrent = 1 AND schoolId = :schoolId LIMIT 1")
    suspend fun currentTerm(schoolId: String): Term?

    /** 只清本校的当前标记。全局清会把别的学校的课表一并"下架"。 */
    @Query("UPDATE term SET isCurrent = 0 WHERE schoolId = :schoolId")
    suspend fun clearCurrentFlag(schoolId: String)

    @Insert
    suspend fun insertTerm(term: Term): Long

    @Update
    suspend fun updateTerm(term: Term)

    @Insert
    suspend fun insertCourse(course: Course): Long

    @Insert
    suspend fun insertSlots(slots: List<CourseSlot>)

    @Query("SELECT * FROM course WHERE termId = :termId")
    fun observeCourses(termId: Long): Flow<List<Course>>

    @Query("SELECT * FROM course_slot WHERE termId = :termId")
    fun observeSlots(termId: Long): Flow<List<CourseSlot>>

    @Query("DELETE FROM course_slot WHERE termId = :termId")
    suspend fun deleteSlots(termId: Long)

    @Query("DELETE FROM course WHERE termId = :termId")
    suspend fun deleteCourses(termId: Long)

    @Query("SELECT * FROM course_slot WHERE id = :id")
    suspend fun slotById(id: Long): CourseSlot?

    /** 本校有没有导入过课表。没有的话，校历和签到入口都不该被拉起。 */
    @Query(
        "SELECT COUNT(*) FROM course_slot WHERE termId IN " +
            "(SELECT id FROM term WHERE schoolId = :schoolId)"
    )
    suspend fun countSlots(schoolId: String): Int

    @Update
    suspend fun updateSlot(slot: CourseSlot)

    @Delete
    suspend fun deleteSlot(slot: CourseSlot)

    @Query("DELETE FROM course_slot WHERE courseId = :courseId")
    suspend fun deleteSlotsOfCourse(courseId: Long)

    @Query("SELECT * FROM course WHERE id = :id")
    suspend fun courseById(id: Long): Course?

    @Update
    suspend fun updateCourse(course: Course)

    /** 公选课开关：null = 跟随课程性质。 */
    @Query("UPDATE course SET publicCourseOverride = :value WHERE id = :courseId")
    suspend fun setPublicCourseOverride(courseId: Long, value: Boolean?)

    @Delete
    suspend fun deleteCourse(course: Course)

    @Insert
    suspend fun insertSlot(slot: CourseSlot): Long

    @Query(
        "SELECT COUNT(*) FROM course_slot WHERE termId IN " +
            "(SELECT id FROM term WHERE schoolId = :schoolId)"
    )
    suspend fun slotCount(schoolId: String): Int

    @Query("SELECT * FROM period_time ORDER BY idx")
    fun observePeriods(): Flow<List<PeriodTime>>

    /** 删除节次大于 [maxIdx] 的行。换学校/换季写作息时用来清掉旧模板多出来的尾巴。 */
    @Query("DELETE FROM period_time WHERE idx > :maxIdx")
    suspend fun deletePeriodsAbove(maxIdx: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeriods(periods: List<PeriodTime>)

    // ---- 停课 / 调课 ----

    /** 停课/调课只读本校的：别的学校的 override 与本校 slot 无关，读进来只会添乱。 */
    @Query(
        "SELECT o.* FROM slot_override o " +
            "JOIN course_slot s ON o.slotId = s.id " +
            "JOIN term t ON s.termId = t.id " +
            "WHERE t.schoolId = :schoolId"
    )
    fun observeOverrides(schoolId: String): Flow<List<SlotOverride>>

    @Query("SELECT * FROM slot_override WHERE slotId = :slotId")
    suspend fun overridesOfSlot(slotId: Long): List<SlotOverride>

    @Insert
    suspend fun insertOverride(override: SlotOverride): Long

    @Query("DELETE FROM slot_override WHERE slotId = :slotId")
    suspend fun deleteOverridesOfSlot(slotId: Long)

    @Query("UPDATE slot_override SET weekMask = :mask WHERE id = :id")
    suspend fun updateOverrideMask(id: Long, mask: Int)

    @Query("DELETE FROM slot_override WHERE id = :id")
    suspend fun deleteOverrideById(id: Long)

    @Query(
        "DELETE FROM slot_override WHERE slotId IN " +
            "(SELECT s.id FROM course_slot s JOIN term t ON s.termId = t.id WHERE t.schoolId = :schoolId)"
    )
    suspend fun clearOverridesOfSchool(schoolId: String)

    // ---- 多校数据归属修正（0.40.1 一次性回填）----

    @Query("SELECT DISTINCT schoolId FROM term")
    suspend fun distinctTermSchools(): List<String>

    @Query("UPDATE term SET schoolId = :to WHERE schoolId = :from")
    suspend fun reassignTerms(from: String, to: String)

    @Query("UPDATE course SET schoolId = :to WHERE schoolId = :from")
    suspend fun reassignCourses(from: String, to: String)
}

@Dao
interface NewsDao {

    /** 只读当前学校的条目。跨校混排就是从这里漏出去的。 */
    @Query("SELECT * FROM news WHERE schoolId = :schoolId ORDER BY publishedAt DESC, id DESC LIMIT 200")
    fun observeAll(schoolId: String): Flow<List<NewsItem>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(items: List<NewsItem>)

    @Query("UPDATE news SET readAt = :timestamp WHERE id = :id")
    suspend fun markRead(id: Long, timestamp: Long)

    @Query("UPDATE news SET contentBlocks = :blocks, coverUrl = :cover, contentFetched = 1 WHERE id = :id")
    suspend fun saveContent(id: Long, blocks: String, cover: String)

    @Query("SELECT * FROM news WHERE id = :id")
    suspend fun findById(id: Long): NewsItem?

    @Query("SELECT MAX(id) FROM news")
    suspend fun maxId(): Long?

    @Query("SELECT COUNT(*) FROM news WHERE schoolId = :schoolId")
    suspend fun count(schoolId: String): Int

    /** 只清当前学校：切到别的学校再切回来，那边的已读与正文缓存还在。 */
    @Query("DELETE FROM news WHERE schoolId = :schoolId")
    suspend fun clear(schoolId: String)
}
