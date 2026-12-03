package app.nbult.lite.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 历史课表的归属修正。
 *
 * 判定只允许一种改法：**库里全是 nbu、而用户当前不是 nbu** → 把这些学期判给当前学校。
 * 其余情况一律不动 —— 把别人的课表改到错误的学校名下，比空着更难恢复。
 */
class SchoolBackfillTest {

    @Test
    fun `宁大用户不改`() {
        assertNull(SchoolBackfill.targetSchool("nbu", listOf("nbu")))
        assertNull(SchoolBackfill.targetSchool("nbu", emptyList()))
    }

    @Test
    fun `外校用户的历史数据判给当前学校`() {
        assertEquals("xtu", SchoolBackfill.targetSchool("xtu", listOf("nbu")))
        assertEquals("csmy", SchoolBackfill.targetSchool("csmy", listOf("nbu")))
    }

    @Test
    fun `已经多校并存时不动`() {
        // 说明用户已经在新版本里按校导过课表，任何自动改写都可能张冠李戴
        assertNull(SchoolBackfill.targetSchool("xtu", listOf("nbu", "xtu")))
        assertNull(SchoolBackfill.targetSchool("xtu", listOf("csmy")))
    }

    @Test
    fun `空库与空 id 不动`() {
        assertNull(SchoolBackfill.targetSchool("xtu", emptyList()))
        assertNull(SchoolBackfill.targetSchool("", listOf("nbu")))
    }
}
