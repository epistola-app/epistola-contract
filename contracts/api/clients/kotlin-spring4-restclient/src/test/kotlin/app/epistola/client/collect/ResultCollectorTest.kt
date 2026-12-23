// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.collect

import app.epistola.client.error.ProblemDetailException
import io.mockk.every
import io.mockk.mockk
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResultCollectorTest {

    private val objectMapper = JsonMapper()

    private fun ndjsonResponse(vararg lines: String) = ByteArrayInputStream(lines.joinToString("\n").toByteArray())

    private fun resultLine(
        sequence: Long = 100,
        requestId: String = "req-1",
        status: String = "completed",
        documentId: String? = "doc-1",
        correlationId: String? = "corr-1",
    ): String = objectMapper.writeValueAsString(
        mapOf(
            "sequence" to sequence,
            "requestId" to requestId,
            "status" to status,
            "documentId" to documentId,
            "correlationId" to correlationId,
            "templateKey" to "invoice",
            "registry" to "exchange.example.org",
            "namespace" to "team-a",
            "catalogKey" to "letters",
            "version" to "1.4.0",
            "completedAt" to "2026-04-24T10:00:00Z",
        ),
    )

    @Suppress("ktlint:standard:function-signature")
    private fun metaLine(hasMore: Boolean, count: Int, lastSequence: Long = 0) =
        """{"_meta":true,"hasMore":$hasMore,"resultCount":$count,"lastSequence":$lastSequence,"partitions":{"total":12,"mine":[0,1,2,3],"hash":"murmur3"}}"""

    @Test
    fun `parses NDJSON results correctly`() {
        val results = mutableListOf<ResultCollector.GenerationResult>()

        val restClient = mockRestClient(
            ndjsonResponse(
                resultLine(sequence = 100, requestId = "r1", status = "completed", documentId = "d1"),
                resultLine(sequence = 101, requestId = "r2", status = "failed", documentId = null),
                metaLine(hasMore = false, count = 2, lastSequence = 101),
            ),
        )

        val collector = buildCollector(restClient) { results.add(it) }
        val result = collector.collectOnce()

        assertEquals(2, result.count)
        assertFalse(result.hasMore)
        assertEquals(100, results[0].sequence)
        assertEquals("r1", results[0].requestId)
        assertEquals("completed", results[0].status)
        assertEquals(101, results[1].sequence)
        assertEquals("r2", results[1].requestId)
        assertEquals("failed", results[1].status)
        assertNull(results[1].documentId, "an explicit JSON null is missing, not the string \"null\"")
    }

    @Test
    fun `parses the catalog a result rendered, and a null release for a result rendered from a draft`() {
        val results = mutableListOf<ResultCollector.GenerationResult>()
        val current = objectMapper.writeValueAsString(
            mapOf(
                "sequence" to 100,
                "requestId" to "r1",
                "status" to "completed",
                "registry" to "exchange.example.org",
                "namespace" to "team-a",
                "catalogKey" to "letters",
                "version" to "1.4.0",
                "releaseId" to "k7m2x9qa",
                "releaseName" to null,
            ),
        )
        val fromDraft = objectMapper.writeValueAsString(
            mapOf(
                "sequence" to 101,
                "requestId" to "r2",
                "status" to "completed",
                "registry" to "exchange.example.org",
                "namespace" to "team-a",
                "catalogKey" to "letters",
                "version" to null,
                "releaseId" to "h3v9p6db",
                "releaseName" to "Redesign 2027",
            ),
        )
        val restClient = mockRestClient(ndjsonResponse(current, fromDraft, metaLine(hasMore = false, count = 2, lastSequence = 101)))

        buildCollector(restClient) { results.add(it) }.collectOnce()

        assertEquals("exchange.example.org", results[0].registry)
        assertEquals("team-a", results[0].namespace)
        assertEquals("letters", results[0].catalogKey)
        assertEquals("1.4.0", results[0].version)
        assertEquals("k7m2x9qa", results[0].releaseId)
        assertNull(results[0].releaseName)
        assertEquals("exchange.example.org", results[1].registry)
        assertEquals("team-a", results[1].namespace)
        assertEquals("letters", results[1].catalogKey)
        assertNull(results[1].version)
        assertEquals("h3v9p6db", results[1].releaseId)
        assertEquals("Redesign 2027", results[1].releaseName)
    }

    @Test
    fun `parses what an interactive job carries - its data, edited fields and cancel reason`() {
        val results = mutableListOf<ResultCollector.GenerationResult>()
        val data = """{"caseNumber":"Z-2026-0412","amountDue":19.99,"lineCount":3,"paid":false,"reference":null,""" +
            """"citizen":{"name":"J. Jansen","address":{"street":"Kerkstraat 11"}},"tags":["objection","urgent"]}"""
        val submitted = """{"sequence":100,"requestId":"r1","status":"completed","registry":"exchange.example.org",""" +
            """"namespace":"team-a","catalogKey":"letters","cancelReason":null,"data":$data,""" +
            """"editedFields":["/citizen/address/street","/amountDue"]}"""
        val cancelled = """{"sequence":101,"requestId":"r2","status":"cancelled","registry":"exchange.example.org",""" +
            """"namespace":"team-a","catalogKey":"letters","cancelReason":"expired","data":null,"editedFields":null}"""
        val restClient = mockRestClient(ndjsonResponse(submitted, cancelled, metaLine(hasMore = false, count = 2, lastSequence = 101)))

        buildCollector(restClient) { results.add(it) }.collectOnce()

        assertNull(results[0].cancelReason, "an explicit JSON null is missing, not the string \"null\"")
        val parsed = assertNotNull(results[0].data) as Map<*, *>
        assertEquals("Z-2026-0412", parsed["caseNumber"])
        assertEquals(java.math.BigDecimal("19.99"), parsed["amountDue"], "a decimal is kept exactly")
        assertEquals(3, parsed["lineCount"])
        assertEquals(false, parsed["paid"])
        assertTrue(parsed.containsKey("reference") && parsed["reference"] == null, "a null member is kept")
        assertEquals(listOf("objection", "urgent"), parsed["tags"])
        assertEquals("Kerkstraat 11", ((parsed["citizen"] as Map<*, *>)["address"] as Map<*, *>)["street"])
        assertEquals(listOf("/citizen/address/street", "/amountDue"), results[0].editedFields)

        assertEquals("cancelled", results[1].status)
        assertEquals("expired", results[1].cancelReason)
        assertNull(results[1].data)
        assertNull(results[1].editedFields)
    }

    @Test
    fun `parses the context the request gave, on every status, and a missing or null one as null`() {
        val results = mutableListOf<ResultCollector.GenerationResult>()
        val catalog = """"registry":"exchange.example.org","namespace":"team-a","catalogKey":"letters""""
        val completed = """{"sequence":100,"requestId":"r1","status":"completed",$catalog,""" +
            """"context":{"caseId":"ZAAK-2026-0042","notify.reference":"6f1c-2a90","empty":""}}"""
        val failed = """{"sequence":101,"requestId":"r2","status":"failed",$catalog,"context":{"caseId":"ZAAK-2026-0043"}}"""
        val explicitNull = """{"sequence":102,"requestId":"r3","status":"completed",$catalog,"context":null}"""
        val absent = """{"sequence":103,"requestId":"r4","status":"completed",$catalog}"""
        val restClient = mockRestClient(
            ndjsonResponse(completed, failed, explicitNull, absent, metaLine(hasMore = false, count = 4, lastSequence = 103)),
        )

        buildCollector(restClient) { results.add(it) }.collectOnce()

        assertEquals(mapOf("caseId" to "ZAAK-2026-0042", "notify.reference" to "6f1c-2a90", "empty" to ""), results[0].context)
        assertEquals(mapOf("caseId" to "ZAAK-2026-0043"), results[1].context, "a failed result carries it too")
        assertNull(results[2].context, "an explicit JSON null is missing, not an empty map")
        assertNull(results[3].context, "a server before 2.2 sends none")
    }

    @Test
    fun `a result without the interactive members reads them as null`() {
        val results = mutableListOf<ResultCollector.GenerationResult>()
        val restClient = mockRestClient(ndjsonResponse(resultLine(sequence = 100), metaLine(hasMore = false, count = 1, lastSequence = 100)))

        buildCollector(restClient) { results.add(it) }.collectOnce()

        assertNull(results[0].cancelReason)
        assertNull(results[0].data)
        assertNull(results[0].editedFields)
    }

    /**
     * Jackson 3's `asString()` throws on an array or object, where Jackson 2's `asText()` read `""`.
     * Thrown here, it would fail the whole poll and leave the batch unacknowledged, to be delivered
     * again on every poll after.
     */
    @Test
    fun `a member of an unexpected shape reads as the Spring 6 client reads it, rather than failing the poll`() {
        val results = mutableListOf<ResultCollector.GenerationResult>()
        val line = """{"sequence":100,"requestId":"r1","status":"failed","registry":"exchange.example.org",""" +
            """"namespace":"team-a","catalogKey":"letters","error":{"code":"render-failed"}}"""
        val restClient = mockRestClient(ndjsonResponse(line, metaLine(hasMore = false, count = 1, lastSequence = 100)))

        val outcome = buildCollector(restClient) { results.add(it) }.collectOnce()

        assertEquals(1, outcome.count)
        assertEquals("", results.single().error)
    }

    @Test
    fun `a result's data goes back into a generation request unchanged`() {
        val results = mutableListOf<ResultCollector.GenerationResult>()
        val data = """{"caseNumber":"Z-2026-0412","amountDue":19.99,"precise":0.1000000000000000055511151231257827,""" +
            """"big":12345678901234567890,"paid":false,"reference":null,"citizen":{"name":"J. Jansen"},"tags":["a",1,true]}"""
        val line = """{"sequence":100,"requestId":"r1","status":"failed","registry":"exchange.example.org",""" +
            """"namespace":"team-a","catalogKey":"letters","data":$data,"editedFields":[]}"""
        val restClient = mockRestClient(ndjsonResponse(line, metaLine(hasMore = false, count = 1, lastSequence = 100)))

        buildCollector(restClient) { results.add(it) }.collectOnce()

        val request = app.epistola.client.model.GenerateDocumentRequest(
            namespace = "team-a",
            catalogKey = "letters",
            templateKey = "objection-decision",
            data = assertNotNull(results[0].data),
        )
        val sent = objectMapper.writeValueAsString(request)
        assertTrue(sent.contains("\"data\":$data"), "every value is sent back as received: $sent")
        assertEquals(emptyList(), results[0].editedFields)
    }

    @Test
    fun `a problem response is raised as a ProblemDetailException carrying its status, not parsed as results`() {
        val problem = """{"type":"https://epistola.app/errors/permission-denied","title":"Permission Denied","status":403,"detail":"Insufficient permissions","instance":"/api/tenants/demo/generation/collect"}"""
        val headers = HttpHeaders().apply { contentType = MediaType.APPLICATION_PROBLEM_JSON }
        val handled = AtomicInteger()
        val restClient = mockRestClient(ByteArrayInputStream(problem.toByteArray()), HttpStatus.FORBIDDEN, headers)

        val collector = buildCollector(restClient) { handled.incrementAndGet() }
        val error = assertFailsWith<ProblemDetailException> { collector.collectOnce() }

        assertEquals(403, error.statusCode.value())
        assertEquals("Permission Denied", error.title)
        assertEquals("Insufficient permissions", error.detail)
        assertEquals(0, handled.get())
    }

    @Test
    fun `an error response that is not a problem is raised as Spring's HTTP error, not parsed as results`() {
        val restClient = mockRestClient(ByteArrayInputStream("<html>maintenance</html>".toByteArray()), HttpStatus.SERVICE_UNAVAILABLE)

        val collector = buildCollector(restClient) { }
        val error = assertFailsWith<HttpServerErrorException> { collector.collectOnce() }

        assertEquals(503, error.statusCode.value())
    }

    @Test
    fun `a result line without a sequence is refused with a message naming the line`() {
        val restClient = mockRestClient(ndjsonResponse("""{"requestId":"r1","status":"completed"}"""))

        val collector = buildCollector(restClient) { }
        val error = assertFailsWith<IllegalStateException> { collector.collectOnce() }

        assertTrue(error.message!!.contains("sequence"), error.message)
    }

    @Test
    fun `handles empty response`() {
        val results = mutableListOf<ResultCollector.GenerationResult>()
        val restClient = mockRestClient(ndjsonResponse(metaLine(hasMore = false, count = 0)))
        val collector = buildCollector(restClient) { results.add(it) }

        val result = collector.collectOnce()

        assertEquals(0, result.count)
        assertFalse(result.hasMore)
        assertTrue(results.isEmpty())
    }

    @Test
    fun `hasMore true when more results available`() {
        val restClient = mockRestClient(
            ndjsonResponse(resultLine(), metaLine(hasMore = true, count = 1, lastSequence = 100)),
        )
        val collector = buildCollector(restClient) { }

        assertTrue(collector.collectOnce().hasMore)
    }

    @Test
    fun `updates partition assignment from meta`() {
        val restClient = mockRestClient(
            ndjsonResponse(metaLine(hasMore = false, count = 0)),
        )
        val collector = buildCollector(restClient) { }

        assertNull(collector.partitionAssignment)
        collector.collectOnce()
        assertNotNull(collector.partitionAssignment)
        assertEquals(12, collector.partitionAssignment!!.total)
        assertEquals(listOf(0, 1, 2, 3), collector.partitionAssignment!!.mine)
    }

    @Test
    fun `partitionFor computes correct partition`() {
        val restClient = mockRestClient(
            ndjsonResponse(metaLine(hasMore = false, count = 0)),
        )
        val collector = buildCollector(restClient) { }
        collector.collectOnce() // load partitions

        val partition = collector.partitionFor("test-key")
        assertNotNull(partition)
        assertTrue(partition in 0 until 12)
    }

    @Test
    fun `partitionFor returns null before first poll`() {
        val collector = buildCollector(mockk()) { }
        assertNull(collector.partitionFor("test-key"))
    }

    @Test
    fun `isMyPartition checks against assigned partitions`() {
        val restClient = mockRestClient(
            ndjsonResponse(metaLine(hasMore = false, count = 0)),
        )
        val collector = buildCollector(restClient) { }
        collector.collectOnce()

        // At least one key should route to our partitions [0,1,2,3] out of 12
        val foundMine = (0..100).any { collector.isMyPartition("key-$it") }
        assertTrue(foundMine, "Expected at least one key to route to our partitions")
    }

    @Test
    fun `routingKeyToMe returns original key if already mine`() {
        val restClient = mockRestClient(
            ndjsonResponse(metaLine(hasMore = false, count = 0)),
        )
        val collector = buildCollector(restClient) { }
        collector.collectOnce()

        // Find a key that already routes to our partitions
        val myKey = (0..1000).map { "key-$it" }.first { collector.isMyPartition(it) }
        assertEquals(myKey, collector.routingKeyToMe(myKey))
    }

    @Test
    fun `metrics listener receives poll events`() {
        var pollCount = 0
        var lastCount = -1
        val listener = object : ResultCollector.MetricsListener {
            override fun onPoll(count: Int, hasMore: Boolean, durationMs: Long, error: Exception?) {
                pollCount++
                lastCount = count
            }

            override fun onPartitionChange(
                oldAssignment: ResultCollector.PartitionAssignment?,
                newAssignment: ResultCollector.PartitionAssignment,
            ) {}
        }

        val restClient = mockRestClient(
            ndjsonResponse(
                resultLine(sequence = 100),
                metaLine(hasMore = false, count = 1, lastSequence = 100),
            ),
        )
        val collector = buildCollector(restClient, metricsListener = listener) { }
        collector.collectOnce()

        assertEquals(1, pollCount)
        assertEquals(1, lastCount)
    }

    @Test
    fun `stop terminates poll loop`() {
        val restClient = mockRestClient(ndjsonResponse(metaLine(hasMore = false, count = 0)))
        val collector = buildCollector(restClient, registerShutdownHook = false) { }

        val thread = Thread { collector.start() }
        thread.start()
        Thread.sleep(200)
        collector.stop()
        thread.join(1000)

        assertFalse(thread.isAlive)
    }

    @Test
    fun `kick wakes a backed-off collector within kickInterval`() {
        // Empty responses every poll → currentInterval will back off all the way
        // to maxInterval after the first couple of polls. With multiplier=3.0 and
        // min=50ms, max=10s, the backoff sequence is 50ms → 150ms → 450ms → … →
        // 10s, reached within ~5 polls.
        val restClient = mockRestClient(ndjsonResponse(metaLine(hasMore = false, count = 0)))

        // Backoff is "settled" after 4 polls: currentInterval = 50 * 3^4 = 4050ms,
        // well above the 200ms kickInterval, so kick() will not be a no-op.
        val backoffSettled = CountDownLatch(4)
        // Latch installed by the test thread immediately before kick(); the next
        // onPoll callback decrements it. Using AtomicReference so the listener
        // sees the latest assignment without needing synchronization.
        val nextPollLatch = AtomicReference<CountDownLatch?>(null)
        val nextPollTime = AtomicLong(Long.MIN_VALUE)
        val totalPolls = AtomicInteger(0)

        val collector = ResultCollector.builder()
            .restClient(restClient)
            .tenantKey("acme-corp")
            .minInterval(Duration.ofMillis(50))
            .maxInterval(Duration.ofSeconds(10))
            .kickInterval(Duration.ofMillis(200))
            .backoffMultiplier(3.0)
            .objectMapper(objectMapper)
            .registerShutdownHook(false)
            .handler { }
            .metricsListener(object : ResultCollector.MetricsListener {
                override fun onPoll(count: Int, hasMore: Boolean, durationMs: Long, error: Exception?) {
                    totalPolls.incrementAndGet()
                    backoffSettled.countDown()
                    val latch = nextPollLatch.get()
                    if (latch != null && latch.count > 0) {
                        nextPollTime.compareAndSet(Long.MIN_VALUE, System.currentTimeMillis())
                        latch.countDown()
                    }
                }
                override fun onPartitionChange(
                    oldAssignment: ResultCollector.PartitionAssignment?,
                    newAssignment: ResultCollector.PartitionAssignment,
                ) = Unit
            })
            .build()

        val thread = Thread { collector.start() }
        thread.start()

        try {
            // Wait deterministically for backoff to accumulate instead of
            // sleeping a fixed duration.
            assertTrue(
                backoffSettled.await(10, TimeUnit.SECONDS),
                "Backoff didn't accumulate (${totalPolls.get()} polls in 10s)",
            )

            // Install the kick latch *before* calling kick(), so we can't miss
            // the wake-up poll. kickAt is captured immediately before kick() —
            // the next decrement comes from a poll whose listener runs after
            // kick(), so its timestamp is ≥ kickAt.
            val kickLatch = CountDownLatch(1)
            nextPollLatch.set(kickLatch)
            val kickAt = System.currentTimeMillis()
            collector.kick()

            // Generous timeout — kickInterval is 200ms but CI runners can stall.
            assertTrue(
                kickLatch.await(5, TimeUnit.SECONDS),
                "No poll recorded within 5s after kick (totalPolls=${totalPolls.get()})",
            )

            val firstPostKickPoll = nextPollTime.get()
            check(firstPostKickPoll != Long.MIN_VALUE) { "kick latch released without timestamp" }
            val latencyMs = firstPostKickPoll - kickAt
            // kickInterval (200ms) + generous slack for scheduling jitter and
            // poll execution on loaded CI runners.
            assertTrue(
                latencyMs in 0..1000,
                "Kick should produce a poll within ~1s; got ${latencyMs}ms",
            )
        } finally {
            collector.stop()
            thread.join(2000)
        }
    }

    @Test
    fun `kick is a no-op when already polling fast`() {
        // currentInterval starts at minInterval = 50ms. kickInterval = 200ms.
        // Since 50 <= 200, kick() should be a no-op and the next poll
        // fires when minInterval expires, not when kick was called.
        val restClient = mockRestClient(ndjsonResponse(metaLine(hasMore = false, count = 0)))
        val pollCount = AtomicInteger(0)
        val collector = ResultCollector.builder()
            .restClient(restClient)
            .tenantKey("acme-corp")
            .minInterval(Duration.ofMillis(50))
            .maxInterval(Duration.ofSeconds(10))
            .kickInterval(Duration.ofMillis(200))
            .objectMapper(objectMapper)
            .registerShutdownHook(false)
            .handler { }
            .metricsListener(object : ResultCollector.MetricsListener {
                override fun onPoll(count: Int, hasMore: Boolean, durationMs: Long, error: Exception?) {
                    pollCount.incrementAndGet()
                }
                override fun onPartitionChange(
                    oldAssignment: ResultCollector.PartitionAssignment?,
                    newAssignment: ResultCollector.PartitionAssignment,
                ) = Unit
            })
            .build()

        val thread = Thread { collector.start() }
        thread.start()
        Thread.sleep(20) // first poll fires immediately, currentInterval becomes 50ms
        // Kick repeatedly in fast-mode — should not change anything because
        // 50ms < 200ms kickInterval.
        repeat(10) { collector.kick() }
        Thread.sleep(80)
        val countAfter = pollCount.get()
        collector.stop()
        thread.join(1000)

        // Without kicks: should poll ~2-3 times in 100ms at 50ms minInterval.
        // With our broken kicks: also ~2-3. We assert it's not "way more".
        assertTrue(
            countAfter <= 5,
            "Kick in fast-mode should be a no-op; got $countAfter polls in ~100ms (expected ~2-3)",
        )
    }

    @Test
    fun `builder rejects invalid kick interval`() {
        assertFailsWith<IllegalArgumentException> { ResultCollector.builder().kickInterval(Duration.ZERO) }
    }

    @Test
    fun `builder rejects invalid backoff multiplier`() {
        assertFailsWith<IllegalArgumentException> { ResultCollector.builder().backoffMultiplier(1.0) }
        assertFailsWith<IllegalArgumentException> { ResultCollector.builder().backoffMultiplier(0.5) }
    }

    @Test
    fun `builder rejects invalid batch size`() {
        assertFailsWith<IllegalArgumentException> { ResultCollector.builder().batchSize(0) }
        assertFailsWith<IllegalArgumentException> { ResultCollector.builder().batchSize(10001) }
    }

    @Test
    fun `builder rejects zero min interval`() {
        assertFailsWith<IllegalArgumentException> { ResultCollector.builder().minInterval(Duration.ZERO) }
    }

    @Test
    fun `builder requires restClient`() {
        assertFailsWith<IllegalArgumentException> {
            ResultCollector.builder().tenantKey("t").handler { }.build()
        }
    }

    @Test
    fun `builder requires tenantKey`() {
        assertFailsWith<IllegalArgumentException> {
            ResultCollector.builder().restClient(mockk()).handler { }.build()
        }
    }

    @Test
    fun `builder requires handler`() {
        assertFailsWith<IllegalArgumentException> {
            ResultCollector.builder().restClient(mockk()).tenantKey("t").build()
        }
    }

    @Test
    fun `routingKeyToMe always produces a key that lands here`() {
        val restClient = mockRestClient(ndjsonResponse(metaLine(hasMore = false, count = 0)))
        val collector = buildCollector(restClient) { }
        collector.collectOnce()

        // Trying only the partition numbers this node owns is not enough: "3:key" hashes to
        // wherever it hashes, not to partition 3. With 4 of 12 partitions, most keys need
        // rewriting, and the old fallback returned a foreign key for two thirds of them.
        var rewritten = 0
        for (i in 0 until 100) {
            val key = "order-$i"
            val routed = collector.routingKeyToMe(key)
            assertTrue(routed != null, "routingKeyToMe returned null for $key")
            assertTrue(collector.isMyPartition(routed!!), "routingKeyToMe produced a foreign key: $routed")
            if (routed != key) rewritten++
        }
        assertTrue(rewritten > 0, "with 4 of 12 partitions, most keys should need rewriting")
    }

    @Test
    fun `the interval recovers from a hasMore burst instead of polling flat out`() {
        // hasMore sets the interval to 0 so the next poll is immediate. Once the queue drains, the
        // backoff has to climb again — and `0 * multiplier` is still 0, so without a floor the next
        // request goes out with zero delay, forever, bounded only by round-trip time. Counting
        // polls over a window is what catches it.
        val polls = AtomicInteger()
        val drained = AtomicBoolean(false)
        val restClient = mockRestClientPerCall {
            polls.incrementAndGet()
            // One burst, then nothing: hasMore first, empty from then on.
            if (drained.compareAndSet(false, true)) {
                ndjsonResponse(resultLine(sequence = 1), metaLine(hasMore = true, count = 1))
            } else {
                ndjsonResponse(metaLine(hasMore = false, count = 0))
            }
        }

        val collector = ResultCollector.builder()
            .restClient(restClient)
            .tenantKey("acme-corp")
            .minInterval(Duration.ofMillis(200))
            .maxInterval(Duration.ofSeconds(5))
            .handler { }
            .objectMapper(objectMapper)
            .registerShutdownHook(false)
            .build()

        val loop = Thread({ collector.start() }, "collector-loop")
        loop.start()
        try {
            Thread.sleep(600)
        } finally {
            collector.stop()
            loop.join(5_000)
        }

        // With a 200ms floor and a 3x multiplier: burst, then ~200ms, ~600ms — a handful of polls.
        // Without the floor this runs into the thousands.
        assertTrue(polls.get() < 20, "expected the loop to back off, but it polled ${polls.get()} times")
    }

    // --- Helpers ---

    @Suppress("ktlint:standard:function-signature")
    private fun buildCollector(
        restClient: RestClient,
        metricsListener: ResultCollector.MetricsListener? = null,
        registerShutdownHook: Boolean = false,
        handler: (ResultCollector.GenerationResult) -> Unit,
    ) = ResultCollector.builder()
        .restClient(restClient)
        .tenantKey("acme-corp")
        .minInterval(Duration.ofMillis(50))
        .handler(handler)
        .objectMapper(objectMapper)
        .registerShutdownHook(registerShutdownHook)
        .apply { if (metricsListener != null) metricsListener(metricsListener) }
        .build()

    /**
     * Like [mockRestClient], but calls [nextBody] per poll. A single [ByteArrayInputStream] is
     * exhausted after the first read, so loop tests need a fresh one each time.
     */
    @Suppress("UNCHECKED_CAST")
    private fun mockRestClientPerCall(nextBody: () -> ByteArrayInputStream): RestClient {
        val convertibleResponse = mockk<RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse> {
            every { body } answers { nextBody() }
            every { headers } returns HttpHeaders()
            every { statusCode } returns HttpStatus.OK
            every { statusText } returns HttpStatus.OK.reasonPhrase
        }

        val requestBodyUriSpec = mockk<RestClient.RequestBodyUriSpec>()
        val requestBodySpec = mockk<RestClient.RequestBodySpec>()

        every { requestBodyUriSpec.uri(any<String>(), any<String>()) } returns requestBodySpec
        every { requestBodySpec.contentType(any()) } returns requestBodySpec
        every { requestBodySpec.accept(any()) } returns requestBodySpec
        every { requestBodySpec.header(any(), any<String>()) } returns requestBodySpec
        every { requestBodySpec.body(any<String>()) } returns requestBodySpec
        every { requestBodySpec.exchange<ResultCollector.CollectResult>(any()) } answers {
            val handler = firstArg<RestClient.RequestHeadersSpec.ExchangeFunction<ResultCollector.CollectResult>>()
            handler.exchange(mockk(), convertibleResponse)
        }

        val restClient = mockk<RestClient>()
        every { restClient.method(any()) } returns requestBodyUriSpec

        return restClient
    }

    @Suppress("UNCHECKED_CAST")
    private fun mockRestClient(
        responseBody: ByteArrayInputStream,
        status: HttpStatus = HttpStatus.OK,
        responseHeaders: HttpHeaders = HttpHeaders(),
    ): RestClient {
        val convertibleResponse = mockk<RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse> {
            every { body } returns responseBody
            every { headers } returns responseHeaders
            every { statusCode } returns status
            every { statusText } returns status.reasonPhrase
        }

        val requestBodyUriSpec = mockk<RestClient.RequestBodyUriSpec>()
        val requestBodySpec = mockk<RestClient.RequestBodySpec>()

        every { requestBodyUriSpec.uri(any<String>(), any<String>()) } returns requestBodySpec
        every { requestBodySpec.contentType(any()) } returns requestBodySpec
        every { requestBodySpec.accept(any()) } returns requestBodySpec
        every { requestBodySpec.header(any(), any<String>()) } returns requestBodySpec
        every { requestBodySpec.body(any<String>()) } returns requestBodySpec
        every { requestBodySpec.exchange<ResultCollector.CollectResult>(any()) } answers {
            val handler = firstArg<RestClient.RequestHeadersSpec.ExchangeFunction<ResultCollector.CollectResult>>()
            handler.exchange(mockk(), convertibleResponse)
        }

        val restClient = mockk<RestClient>()
        every { restClient.method(any()) } returns requestBodyUriSpec

        return restClient
    }
}
