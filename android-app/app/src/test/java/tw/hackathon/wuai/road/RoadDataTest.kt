package tw.hackathon.wuai.road

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 移植自 AI_race tests/core.test.mjs（展示事件）與 tests/routes.test.mjs。 */
class RoadDataTest {

    private val config = AppConfig(
        segments = listOf(Segment("S1", "騎樓", emptyList()), Segment("S2", "人行道", emptyList())),
        routes = listOf(
            Route("A", "原路線", listOf("S1"), 0),
            Route("B", "替代路線", listOf("S2"), 0),
        ),
        alternatives = mapOf("A" to "B"),
        categories = listOf(Category("goods", "雜物或貨物", 1.0)),
        profiles = emptyList(),
    )
    private val now = 1_794_000_000_000L

    private fun report(id: String = "test_0001", seg: String = "S1") =
        NewReport(id, seg, "goods", EventSource.MANUAL, "測試", now)

    @Test fun `公開展示事件可重送、依序查證與排除`() {
        var t = now
        val store = EventStore(config) { t }
        assertEquals(EventStatus.PENDING, store.create(report()).event.status)
        assertTrue(store.create(report()).duplicate)
        assertEquals(1, store.list().size)
        assertEquals(EventState.EXPIRED, store.list()[0].state(now + 3_600_000))
        try { store.setStatus("test_0001", EventStatus.CLEARED); fail() } catch (e: IllegalStateException) {
            assertEquals("狀態變更順序錯誤", e.message)
        }
        store.setStatus("test_0001", EventStatus.ONSITE)
        store.setStatus("test_0001", EventStatus.ONSITE)
        t += 1000
        assertEquals(3, store.setStatus("test_0001", EventStatus.CLEARED).history.size)
        assertEquals(EventState.CLEARED, store.list()[0].state(now))
        try { store.setStatus("test_0001", EventStatus.PENDING); fail() } catch (_: IllegalStateException) {}
        assertTrue(EventStore(config) { now }.list().isEmpty())
    }

    @Test fun `原路線有回報時切換到沒有回報的替代路線`() {
        val store = EventStore(config) { now }
        store.create(report())
        val events = store.list()
        assertEquals(1, RouteLogic.check(config.route("A")!!, events, now).active.size)
        val alt = RouteLogic.alternative(config, "A", events, now)
        assertTrue(alt is RouteLogic.Alternative.Switched && alt.route.id == "B")
        assertTrue(RouteLogic.summaryText(config, RouteLogic.check(config.route("B")!!, events, now), now).contains("沒有有效的路障回報"))
    }

    @Test fun `替代路線有回報或沒有替代路線時，保持原路線`() {
        val store = EventStore(config) { now }
        store.create(report(seg = "S2"))
        assertEquals(RouteLogic.Alternative.AltHasReports, RouteLogic.alternative(config, "A", store.list(), now))
        assertEquals(RouteLogic.Alternative.NoneWalked, RouteLogic.alternative(config, "B", store.list(), now))
    }

    @Test fun `時間顯示`() {
        assertEquals("30 秒前", timeAgo(now - 30_000, now))
        assertEquals("10 分鐘前", timeAgo(now - 600_000, now))
        assertEquals("2 小時前", timeAgo(now - 7_200_000, now))
    }
}
