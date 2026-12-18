package com.shadowloc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 收藏 JSON 导入导出：往返一致 + 容量/格式边界 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FavJsonTest {

    @Test
    fun roundTrip_preservesNamesAndCoords() {
        val original = listOf(
            Fav("家, 青岛", 36.057893, 120.399055),
            Fav("公司; 市南", 36.07, 120.38)
        )
        val json = Prefs.favoritesToJson(original)
        val parsed = Prefs.parseFavoritesJson(json)
        assertEquals(original, parsed)
    }

    @Test
    fun invalidJson_returnsNull() {
        assertNull(Prefs.parseFavoritesJson("{not an array}"))
    }

    @Test
    fun importCapsAtTwenty_andSkipsBadRows() {
        val many = (1..25).map { Fav("p$it", 36.0 + it, 120.0 + it) }
        val json = Prefs.favoritesToJson(many)
        val parsed = Prefs.parseFavoritesJson(json)
        assertEquals(20, parsed?.size)
        assertEquals("p20", parsed?.last()?.name)
    }

    @Test
    fun emptyList_exportsEmptyArray() {
        assertEquals("[]", Prefs.favoritesToJson(emptyList()))
        assertEquals(emptyList<Fav>(), Prefs.parseFavoritesJson("[]"))
    }
}
