// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Numerics;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using Epistola.Client.Http;
using Newtonsoft.Json;
using Newtonsoft.Json.Linq;

namespace Epistola.Client.Collect;

/// <summary>
/// Collects generation results via the <c>/generation/collect</c> endpoint with NDJSON streaming,
/// compression, and adaptive polling.
///
/// Results are processed one at a time — the response is never loaded into memory. Results from your
/// node are returned first; orphaned results from dead nodes follow.
///
/// Features: NDJSON streaming (constant memory); compression (gzip built-in, lz4/zstd auto-detected
/// when the libraries are present); adaptive polling (immediate on hasMore, exponential backoff when
/// idle); sequence-based acknowledgment; partition-aware routing-key helpers; metrics via
/// <see cref="IMetricsListener"/>; thread-safe <see cref="CollectOnce"/>; and a process-exit hook for
/// graceful stop.
///
/// The collector is driven by an <see cref="HttpClient"/> — build one with
/// <see cref="EpistolaHttpClientBuilder"/> so identity/JWT/media-type handlers are applied.
/// </summary>
public sealed class ResultCollector
{
    private readonly HttpClient _http;
    private readonly string _tenantKey;
    private readonly int _batchSize;
    private readonly TimeSpan _minInterval;
    private readonly TimeSpan _maxInterval;
    private readonly TimeSpan _kickInterval;
    /// <summary>
    /// How many prefixes <see cref="RoutingKeyToMe"/> tries before giving up. Reaching this means
    /// every one of a thousand hashes missed every partition this node owns.
    /// </summary>
    private const int MaxRoutingKeyAttempts = 1000;

    private readonly double _backoffMultiplier;
    private readonly Action<GenerationResult> _handler;
    private readonly Action<Exception>? _errorHandler;
    private readonly IMetricsListener? _metricsListener;
    private readonly bool _registerShutdownHook;

    private const string VendorJson = "application/vnd.epistola.v2+json";
    private const string Ndjson = "application/vnd.epistola.v2+ndjson";

    private int _running; // 0/1 flag
    private long _currentInterval;

    /// <summary>
    /// What the next poll acknowledges: the last result handled, and the token of its batch when the
    /// server gave one. One object, so a sequence is never sent with the token of another batch;
    /// volatile, because <see cref="Stop"/> reads it on its own thread.
    /// </summary>
    private volatile Acknowledgement? _acknowledgement;
    private readonly int _waitSeconds;
    private readonly CollectTurn _turn = new();
    private static readonly TimeSpan LeaveTimeout = TimeSpan.FromSeconds(5);

    private sealed record Acknowledgement(long Sequence, string? BatchToken);

    private readonly SemaphoreSlim _pollLock = new(1, 1);
    private readonly SemaphoreSlim _wake = new(0, 1);
    private EventHandler? _shutdownHook;

    private static readonly Func<Stream, Stream>? Lz4Decompressor = TryLoadLz4();
    private static readonly Func<Stream, Stream>? ZstdDecompressor = TryLoadZstd();

    private ResultCollector(
        HttpClient http,
        string tenantKey,
        int batchSize,
        TimeSpan minInterval,
        TimeSpan maxInterval,
        TimeSpan kickInterval,
        double backoffMultiplier,
        Action<GenerationResult> handler,
        Action<Exception>? errorHandler,
        IMetricsListener? metricsListener,
        bool registerShutdownHook,
        int waitSeconds)
    {
        _http = http;
        _tenantKey = tenantKey;
        _batchSize = batchSize;
        _minInterval = minInterval;
        _maxInterval = maxInterval;
        _kickInterval = kickInterval;
        _backoffMultiplier = backoffMultiplier;
        _handler = handler;
        _errorHandler = errorHandler;
        _metricsListener = metricsListener;
        _registerShutdownHook = registerShutdownHook;
        _waitSeconds = waitSeconds;
        _currentInterval = (long)minInterval.TotalMilliseconds;
    }

    /// <summary>Creates a new <see cref="ResultCollectorBuilder"/>.</summary>
    public static ResultCollectorBuilder Builder() => new();

    /// <summary>Current partition assignment, updated on each poll from the <c>_meta</c> line.</summary>
    public PartitionAssignment? CurrentPartitionAssignment { get; private set; }

    // --- Partition routing helpers ---

    /// <summary>
    /// Computes the partition number for a routing key using the server's hash (murmur3 x86 32-bit,
    /// seed 0). Returns <c>null</c> if the assignment is not yet known (call after the first poll).
    /// </summary>
    public int? PartitionFor(string routingKey)
    {
        var assignment = CurrentPartitionAssignment;
        // A zero partition count would be a divide-by-zero, not a "no partition" answer. A hash
        // this client does not implement gives no answer either: the wrong algorithm would send
        // results to other nodes, while no routing only loses node affinity.
        if (assignment == null || assignment.Total == 0 || assignment.Hash != "murmur3") return null;
        var hash = Murmur3X86_32(Encoding.UTF8.GetBytes(routingKey), 0);
        return (int)((hash & 0x7FFFFFFF) % assignment.Total);
    }

    /// <summary>Checks whether a routing key would land on one of this node's partitions.</summary>
    public bool IsMyPartition(string routingKey)
    {
        var partition = PartitionFor(routingKey);
        if (partition == null) return false;
        return CurrentPartitionAssignment?.Mine.Contains(partition.Value) ?? false;
    }

    /// <summary>
    /// Returns a routing key that targets one of this node's partitions: the original key when it
    /// already routes here, otherwise a numbered prefix (<c>"0:key"</c>, <c>"1:key"</c>, …) that
    /// does. The search is deterministic, so the same key always yields the same routed key.
    /// Returns <c>null</c> when the assignment is unknown, or in the vanishingly unlikely event
    /// that no prefix within <see cref="MaxRoutingKeyAttempts"/> lands here.
    /// </summary>
    /// <remarks>
    /// The prefix is what the server hashes, so a rewritten key is a different key: pass the value
    /// returned here as the request's <c>routingKey</c>, and expect it back on the result.
    /// </remarks>
    public string? RoutingKeyToMe(string key)
    {
        var assignment = CurrentPartitionAssignment;
        if (assignment == null || assignment.Total == 0 || assignment.Mine.Count == 0) return null;
        if (PartitionFor(key) == null) return null;
        if (IsMyPartition(key)) return key;
        // Trying only the partition numbers this node owns is not enough: "3:key" hashes to
        // wherever it hashes, not to partition 3. Only checking the hash of each candidate can
        // tell us, so keep trying prefixes until one lands. With p of n partitions owned, each
        // attempt succeeds with probability p/n, so this converges in a handful of iterations.
        for (var attempt = 0; attempt < MaxRoutingKeyAttempts; attempt++)
        {
            var candidate = $"{attempt}:{key}";
            if (IsMyPartition(candidate)) return candidate;
        }
        return null;
    }

    // --- Poll loop ---

    /// <summary>Starts the adaptive poll loop, blocking the current thread until <see cref="Stop"/>.</summary>
    public void Start() => StartAsync().GetAwaiter().GetResult();

    /// <summary>Starts the adaptive poll loop asynchronously, completing when <see cref="Stop"/> is called.</summary>
    public async Task StartAsync(CancellationToken cancellationToken = default)
    {
        Interlocked.Exchange(ref _running, 1);
        _turn.LoopStarted();
        _currentInterval = (long)_minInterval.TotalMilliseconds;

        if (_registerShutdownHook)
        {
            _shutdownHook = (_, _) => Stop();
            AppDomain.CurrentDomain.ProcessExit += _shutdownHook;
        }

        try
        {
            while (Volatile.Read(ref _running) == 1 && !cancellationToken.IsCancellationRequested)
            {
                try
                {
                    var askedAt = Environment.TickCount64;
                    var result = await CollectOnceAsync(cancellationToken).ConfigureAwait(false);
                    if (Volatile.Read(ref _running) == 0) break;
                    var held = WasHeld(Environment.TickCount64 - askedAt, _waitSeconds);

                    _currentInterval = result.HasMore
                        ? 0
                        : result.Count > 0 || held
                            ? (long)_minInterval.TotalMilliseconds
                            : BackOff(_currentInterval);
                    var pause = _currentInterval;
                    if (_waitSeconds > 0 && !result.HasMore && result.Count == 0)
                    {
                        // When the server held the request, it did the waiting. Otherwise it does not
                        // wait, or not now; a server that stops answers all its waiting requests at
                        // once, so they must not all come back at once.
                        pause = held ? 0 : pause / 2 + Random.Shared.NextInt64(pause / 2 + 1);
                    }

                    await SleepInterruptibly(pause, cancellationToken).ConfigureAwait(false);
                }
                catch (OperationCanceledException)
                {
                    break;
                }
                catch (Exception e)
                {
                    _errorHandler?.Invoke(e);
                    var jitter = Random.Shared.NextInt64(_currentInterval / 2 + 1);
                    _currentInterval = BackOff(_currentInterval);
                    try
                    {
                        await SleepInterruptibly(_currentInterval + jitter, cancellationToken).ConfigureAwait(false);
                    }
                    catch (OperationCanceledException)
                    {
                        break;
                    }
                }
            }
        }
        finally
        {
            if (_turn.LoopEnded()) await LeaveAsync().ConfigureAwait(false);
            RemoveShutdownHook();
        }
    }

    /// <summary>
    /// Whether an empty answer took long enough to call it a wait, so the next poll can follow at once.
    /// Half the time asked for counts: a server may wait shorter. Polling again at once after an answer
    /// that came sooner would be a busy loop with a server that does not wait.
    /// </summary>
    internal static bool WasHeld(long answeredAfterMs, int waitSeconds) =>
        waitSeconds > 0 && answeredAfterMs * 2 >= waitSeconds * 1000L;

    /// <summary>
    /// The next idle interval, floored at <c>minInterval</c> and capped at <c>maxInterval</c>.
    /// </summary>
    /// <remarks>
    /// The floor is not cosmetic. A poll reporting <c>hasMore</c> sets the interval to 0 so the next
    /// one is immediate, and <c>0 * multiplier</c> is still 0 — without the floor, a burst that
    /// drained (or a server that went down mid-burst) would leave the loop polling
    /// <c>/generation/collect</c> flat out, with no path back to a sane interval.
    /// </remarks>
    private long BackOff(long interval)
    {
        var grown = (long)(interval * _backoffMultiplier);
        return Math.Min(Math.Max(grown, (long)_minInterval.TotalMilliseconds), (long)_maxInterval.TotalMilliseconds);
    }

    private async Task SleepInterruptibly(long durationMs, CancellationToken cancellationToken)
    {
        if (durationMs <= 0)
        {
            Drain();
            return;
        }

        await _wake.WaitAsync((int)Math.Min(durationMs, int.MaxValue), cancellationToken).ConfigureAwait(false);
        Drain();
    }

    private void Drain()
    {
        while (_wake.CurrentCount > 0)
        {
            _wake.Wait(0);
        }
    }

    private void Signal()
    {
        try
        {
            _wake.Release();
        }
        catch (SemaphoreFullException)
        {
            // Already signalled — capacity-1 collapse, matching the Kotlin behaviour.
        }
    }

    /// <summary>
    /// Hints that a result is expected soon — shortens the current backoff to <c>kickInterval</c> and
    /// wakes the poll loop. A no-op when already polling fast enough. Safe to call from any thread.
    /// </summary>
    public void Kick()
    {
        if (_currentInterval > (long)_kickInterval.TotalMilliseconds)
        {
            _currentInterval = (long)_kickInterval.TotalMilliseconds;
            Signal();
        }
    }

    /// <summary>Signals the poll loop to stop after the current collection completes.</summary>
    /// <remarks>
    /// With <see cref="ResultCollectorBuilder.WaitSeconds"/>, the collector also tells the server that
    /// this node leaves, so the other nodes get its partitions at once. While the server is holding a
    /// request, this method sends that itself, which ends the wait; otherwise <see cref="StartAsync"/>
    /// sends it before it completes. Let <see cref="StartAsync"/> complete before the process exits.
    /// </remarks>
    public void Stop()
    {
        Interlocked.Exchange(ref _running, 0);
        Signal();
        if (_turn.Stop()) LeaveAsync().GetAwaiter().GetResult();
    }

    /// <summary>
    /// Tells the server that this node stops collecting, with the acknowledgement of what it handled.
    /// The answer is not read: a server that does not know <c>leaving</c> puts results in it, and those
    /// come again. A failure costs time and no results, as the server then finds out by itself.
    /// </summary>
    private async Task LeaveAsync()
    {
        if (_waitSeconds == 0) return;
        try
        {
            using var timeout = new CancellationTokenSource(LeaveTimeout);
            using var request = CollectRequest(1, leaving: true);
            using var response = await _http
                .SendAsync(request, HttpCompletionOption.ResponseHeadersRead, timeout.Token)
                .ConfigureAwait(false);
            response.EnsureSuccessStatusCode();
        }
        catch (Exception e)
        {
            _errorHandler?.Invoke(e);
        }
    }

    private HttpRequestMessage CollectRequest(int limit, bool leaving = false)
    {
        var body = new JObject();
        if (_acknowledgement is { } handled)
        {
            body["acknowledgeUpTo"] = handled.Sequence;
            if (handled.BatchToken != null) body["batchToken"] = handled.BatchToken;
        }
        body["limit"] = limit;
        if (leaving) body["leaving"] = true;
        else if (_waitSeconds > 0) body["waitSeconds"] = _waitSeconds;

        var request = new HttpRequestMessage(HttpMethod.Post, $"tenants/{_tenantKey}/generation/collect")
        {
            Content = new StringContent(body.ToString(Formatting.None), Encoding.UTF8, VendorJson),
        };
        request.Headers.Accept.ParseAdd(Ndjson);
        request.Headers.TryAddWithoutValidation("Accept-Encoding", SupportedEncodings());
        return request;
    }

    /// <summary>Performs a single collection call synchronously. See <see cref="CollectOnceAsync"/>.</summary>
    public CollectResult CollectOnce() => CollectOnceAsync().GetAwaiter().GetResult();

    /// <summary>
    /// Performs a single collection call. Thread-safe — concurrent calls are serialized to prevent
    /// duplicate delivery. Streams the NDJSON response line by line, invoking the handler per result.
    /// If the handler throws, the sequence is not advanced and the batch is redelivered next call.
    /// </summary>
    public async Task<CollectResult> CollectOnceAsync(CancellationToken cancellationToken = default)
    {
        await _pollLock.WaitAsync(cancellationToken).ConfigureAwait(false);
        var startTime = Environment.TickCount64;
        try
        {
            if (_waitSeconds > 0 && !_turn.Ask()) return new CollectResult(0, false);

            using var request = CollectRequest(_batchSize);
            using var response = await _http
                .SendAsync(request, HttpCompletionOption.ResponseHeadersRead, cancellationToken)
                .ConfigureAwait(false);
            response.EnsureSuccessStatusCode();
            // Stop() told the server that this node leaves while it held the request: what is in the
            // answer goes to another node, and nothing acknowledges it here.
            if (_waitSeconds > 0 && !_turn.Answered()) return new CollectResult(0, false);

            var encoding = response.Content.Headers.ContentEncoding.FirstOrDefault();
            await using var raw = await response.Content.ReadAsStreamAsync(cancellationToken).ConfigureAwait(false);
            using var stream = DecompressIfNeeded(raw, encoding);
            using var reader = new StreamReader(stream, Encoding.UTF8);

            var count = 0;
            var hasMore = false;
            long? lastSequenceInBatch = null;
            string? batchToken = null;

            string? line;
            while ((line = await reader.ReadLineAsync(cancellationToken).ConfigureAwait(false)) != null)
            {
                if (string.IsNullOrWhiteSpace(line)) continue;
                var node = ParseLine(line);

                if (node["_meta"] != null && node["_meta"]!.Value<bool>())
                {
                    hasMore = node["hasMore"]?.Value<bool>() ?? false;
                    batchToken = node["batchToken"]?.Value<string>();
                    UpdatePartitionAssignment(node);
                    break;
                }

                var parsed = ParseResult(node);
                _handler(parsed);
                lastSequenceInBatch = parsed.Sequence;
                count++;
            }

            if (lastSequenceInBatch != null)
            {
                _acknowledgement = new Acknowledgement(lastSequenceInBatch.Value, batchToken);
            }

            _metricsListener?.OnPoll(count, hasMore, Environment.TickCount64 - startTime, null);
            return new CollectResult(count, hasMore);
        }
        catch (Exception e)
        {
            _turn.Failed();
            _metricsListener?.OnPoll(0, false, Environment.TickCount64 - startTime, e);
            throw;
        }
        finally
        {
            _pollLock.Release();
        }
    }

    private void UpdatePartitionAssignment(JObject metaNode)
    {
        var partitions = metaNode["partitions"];
        if (partitions == null) return;
        var total = partitions["total"]?.Value<int>();
        var mine = (partitions["mine"] as JArray)?.Select(x => x.Value<int>()).ToList();
        if (total == null || mine == null) return;
        var hash = partitions["hash"]?.Value<string>() ?? "murmur3";

        var newAssignment = new PartitionAssignment(total.Value, mine, hash);
        var old = CurrentPartitionAssignment;
        if (!newAssignment.Equals(old))
        {
            CurrentPartitionAssignment = newAssignment;
            _metricsListener?.OnPartitionChange(old, newAssignment);
        }
    }

    private static GenerationResult ParseResult(JObject node) => new(
        Sequence: node["sequence"]!.Value<long>(),
        RequestId: node["requestId"]!.Value<string>() ?? string.Empty,
        BatchId: node["batchId"]?.Value<string>(),
        Status: node["status"]!.Value<string>() ?? string.Empty,
        DocumentId: node["documentId"]?.Value<string>(),
        CorrelationId: node["correlationId"]?.Value<string>(),
        RoutingKey: node["routingKey"]?.Value<string>(),
        TemplateKey: node["templateKey"]?.Value<string>(),
        VariantKey: node["variantKey"]?.Value<string>(),
        Registry: Required(node, "registry"),
        Namespace: Required(node, "namespace"),
        CatalogKey: Required(node, "catalogKey"),
        Version: node["version"]?.Value<string>(),
        ReleaseId: node["releaseId"]?.Value<string>(),
        ReleaseName: node["releaseName"]?.Value<string>(),
        Filename: node["filename"]?.Value<string>(),
        ContentType: node["contentType"]?.Value<string>(),
        SizeBytes: node["sizeBytes"]?.Value<long?>(),
        Error: node["error"]?.Value<string>(),
        CompletedAt: node["completedAt"]?.Value<string>(),
        CancelReason: node["cancelReason"]?.Value<string>(),
        Data: FreeForm(node["data"]),
        EditedFields: (node["editedFields"] as JArray)?.Select(field => field.Value<string>() ?? string.Empty).ToList(),
        Context: (node["context"] as JObject)?.Properties().ToDictionary(member => member.Name, member => member.Value.Value<string>() ?? string.Empty));

    /// <summary>
    /// Parses one NDJSON line, reading date-like strings as the strings they are. Newtonsoft's
    /// default reads them as local <see cref="DateTime"/>s, which turned <c>completedAt</c> into
    /// the culture's own spelling and would rewrite the offset of a date-time in <c>data</c>.
    /// Numbers are read as the generated models read them, so <see cref="GenerationResult.Data"/>
    /// serializes into a request exactly as an item's <c>Data</c> does.
    /// </summary>
    private static JObject ParseLine(string line)
    {
        using var reader = new JsonTextReader(new StringReader(line)) { DateParseHandling = DateParseHandling.None };
        return JObject.Load(reader);
    }

    /// <summary>
    /// Free-form JSON as the generated models hold it: what Newtonsoft makes of a member typed
    /// <c>object</c> (a <see cref="JObject"/> for an object), and null for an absent or null member.
    /// </summary>
    private static object? FreeForm(JToken? token) =>
        token == null || token.Type == JTokenType.Null ? null : token;

    /// <summary>A member the contract requires on every result line; a line without it is malformed.</summary>
    private static string Required(JObject node, string member) =>
        node[member]?.Value<string>()
        ?? throw new FormatException($"result line {node["sequence"]} has no {member}, which the contract requires");

    private static string SupportedEncodings()
    {
        var encodings = new List<string>();
        if (Lz4Decompressor != null) encodings.Add("lz4");
        if (ZstdDecompressor != null) encodings.Add("zstd");
        encodings.Add("gzip");
        return string.Join(", ", encodings);
    }

    private static Stream DecompressIfNeeded(Stream input, string? encoding) => encoding switch
    {
        "gzip" => new GZipStream(input, CompressionMode.Decompress),
        "lz4" => Lz4Decompressor?.Invoke(input)
            ?? throw new InvalidOperationException("Server sent lz4 but K4os.Compression.LZ4.Streams is not available"),
        "zstd" => ZstdDecompressor?.Invoke(input)
            ?? throw new InvalidOperationException("Server sent zstd but ZstdSharp is not available"),
        _ => input,
    };

    private void RemoveShutdownHook()
    {
        if (_shutdownHook != null)
        {
            AppDomain.CurrentDomain.ProcessExit -= _shutdownHook;
            _shutdownHook = null;
        }
    }

    // Optional decompressors — loaded via reflection to avoid hard dependencies, mirroring Kotlin.
    private static Func<Stream, Stream>? TryLoadLz4()
    {
        try
        {
            // K4os.Compression.LZ4.Streams.LZ4Stream.Decode(Stream, LZ4DecoderSettings, bool)
            var type = Type.GetType("K4os.Compression.LZ4.Streams.LZ4Stream, K4os.Compression.LZ4.Streams");
            var method = type?.GetMethod("Decode", new[] { typeof(Stream) });
            if (method == null) return null;
            return input => (Stream)method.Invoke(null, new object[] { input })!;
        }
        catch
        {
            return null;
        }
    }

    private static Func<Stream, Stream>? TryLoadZstd()
    {
        try
        {
            // ZstdSharp.DecompressionStream(Stream)
            var type = Type.GetType("ZstdSharp.DecompressionStream, ZstdSharp");
            var ctor = type?.GetConstructor(new[] { typeof(Stream) });
            if (ctor == null) return null;
            return input => (Stream)ctor.Invoke(new object[] { input });
        }
        catch
        {
            return null;
        }
    }

    /// <summary>MurmurHash3 x86 32-bit with configurable seed (matches the server's Guava implementation).</summary>
    internal static int Murmur3X86_32(byte[] data, int seed)
    {
        unchecked
        {
            const int c1 = (int)0xcc9e2d51;
            const int c2 = 0x1b873593;
            var h1 = seed;
            var len = data.Length;
            var nblocks = len / 4;

            for (var i = 0; i < nblocks; i++)
            {
                var idx = i * 4;
                var k1 = (data[idx] & 0xFF)
                    | ((data[idx + 1] & 0xFF) << 8)
                    | ((data[idx + 2] & 0xFF) << 16)
                    | ((data[idx + 3] & 0xFF) << 24);

                k1 *= c1;
                k1 = (int)BitOperations.RotateLeft((uint)k1, 15);
                k1 *= c2;
                h1 ^= k1;
                h1 = (int)BitOperations.RotateLeft((uint)h1, 13);
                h1 = (h1 * 5) + unchecked((int)0xe6546b64);
            }

            var tail = nblocks * 4;
            var k = 0;
            switch (len & 3)
            {
                case 3:
                    k ^= (data[tail + 2] & 0xFF) << 16;
                    goto case 2;
                case 2:
                    k ^= (data[tail + 1] & 0xFF) << 8;
                    goto case 1;
                case 1:
                    k ^= data[tail] & 0xFF;
                    k *= c1;
                    k = (int)BitOperations.RotateLeft((uint)k, 15);
                    k *= c2;
                    h1 ^= k;
                    break;
            }

            h1 ^= len;
            h1 ^= (int)((uint)h1 >> 16);
            h1 *= unchecked((int)0x85ebca6b);
            h1 ^= (int)((uint)h1 >> 13);
            h1 *= unchecked((int)0xc2b2ae35);
            h1 ^= (int)((uint)h1 >> 16);

            return h1;
        }
    }

    /// <summary>
    /// A completed or failed generation result, or a cancelled one for a job created with
    /// <c>interactive</c>.
    /// </summary>
    /// <remarks>
    /// <see cref="Registry"/>, <see cref="Namespace"/>, <see cref="CatalogKey"/> and
    /// <see cref="Version"/> name the catalog release the document was rendered from; a
    /// version means nothing without its catalog. <see cref="Registry"/> is always named in
    /// full (<c>exchange.epistola.app</c>), never <c>~</c>. The catalog is always named;
    /// <see cref="Version"/> is null when the document was rendered from a draft.
    /// <see cref="ReleaseId"/> names the release rendered, the draft's when <see cref="Version"/>
    /// is null, and <see cref="ReleaseName"/> is the release's name at render time (null for a
    /// release that has none).
    /// <see cref="Status"/> is the wire value, <c>completed</c> or <c>failed</c>, or <c>cancelled</c>
    /// for a job created with <c>interactive</c> whose form was cancelled or expired (alpha); a later
    /// 2.x may add values, so keep a default branch. <see cref="CompletedAt"/> is the instant exactly
    /// as the server sent it.
    /// <para>
    /// The last three members are alpha (contract ADR 0011) and set only for a job created with
    /// <c>interactive</c>. <see cref="CancelReason"/> is the wire value (<c>caller</c>, <c>user</c>
    /// or <c>expired</c>), set exactly when <see cref="Status"/> is <c>cancelled</c>.
    /// <see cref="Data"/> is the complete data the document rendered from, the person's input
    /// included, on a <c>completed</c> or <c>failed</c> result, and null otherwise. It is typed and
    /// held as the generated <c>GenerateDocumentRequest.Data</c> is (a Newtonsoft
    /// <see cref="JObject"/>), so rendering again passes it straight back as a request's
    /// <c>data</c>. <see cref="EditedFields"/> are the JSON Pointers into <see cref="Data"/> where
    /// it differs from what the caller sent, set and null exactly when <see cref="Data"/> is.
    /// </para>
    /// <para>
    /// <see cref="Context"/> is the <c>context</c> the generation request gave, unchanged: the
    /// caller's own references, on every status. Null when the request gave none, and from a server
    /// before 2.2.
    /// </para>
    /// </remarks>
    public sealed record GenerationResult(
        long Sequence,
        string RequestId,
        string? BatchId,
        string Status,
        string? DocumentId,
        string? CorrelationId,
        string? RoutingKey,
        string? TemplateKey,
        string? VariantKey,
        string Registry,
        string Namespace,
        string CatalogKey,
        string? Version,
        string? ReleaseId,
        string? ReleaseName,
        string? Filename,
        string? ContentType,
        long? SizeBytes,
        string? Error,
        string? CompletedAt,
        string? CancelReason = null,
        object? Data = null,
        IReadOnlyList<string>? EditedFields = null,
        IReadOnlyDictionary<string, string>? Context = null);

    /// <summary>The outcome of one collection call.</summary>
    public sealed record CollectResult(int Count, bool HasMore);

    /// <summary>Partition assignment info from the server.</summary>
    public sealed record PartitionAssignment(int Total, IReadOnlyList<int> Mine, string Hash)
    {
        public bool Equals(PartitionAssignment? other) =>
            other != null && Total == other.Total && Hash == other.Hash && Mine.SequenceEqual(other.Mine);

        public override int GetHashCode() => HashCode.Combine(Total, Hash, Mine.Count);
    }

    /// <summary>Callback interface for observability.</summary>
    public interface IMetricsListener
    {
        /// <summary>Called after each poll completes.</summary>
        void OnPoll(int count, bool hasMore, long durationMs, Exception? error);

        /// <summary>Called when the partition assignment changes.</summary>
        void OnPartitionChange(PartitionAssignment? oldAssignment, PartitionAssignment newAssignment);
    }

    /// <summary>Fluent builder for <see cref="ResultCollector"/>.</summary>
    public sealed class ResultCollectorBuilder
    {
        private HttpClient? _http;
        private string? _tenantKey;
        private int _batchSize = 100;
        private TimeSpan _minInterval = TimeSpan.FromSeconds(1);
        private TimeSpan _maxInterval = TimeSpan.FromSeconds(30);
        private TimeSpan _kickInterval = TimeSpan.FromSeconds(3);
        private double _backoffMultiplier = 3.0;
        private Action<GenerationResult>? _handler;
        private Action<Exception>? _errorHandler;
        private IMetricsListener? _metricsListener;
        private bool _registerShutdownHook = true;
        private int _waitSeconds;

        /// <summary>The <see cref="HttpClient"/> to poll with (build one via <see cref="EpistolaHttpClientBuilder"/>).</summary>
        public ResultCollectorBuilder HttpClient(HttpClient client) { _http = client; return this; }

        /// <summary>The tenant whose results to collect.</summary>
        public ResultCollectorBuilder TenantKey(string tenantKey) { _tenantKey = tenantKey; return this; }

        /// <summary>Maximum results per collection (default: 100).</summary>
        public ResultCollectorBuilder BatchSize(int size)
        {
            if (size is < 1 or > 10000) throw new ArgumentException("batchSize must be between 1 and 10000", nameof(size));
            _batchSize = size;
            return this;
        }

        /// <summary>Minimum poll interval when results are flowing (default: 1s).</summary>
        public ResultCollectorBuilder MinInterval(TimeSpan interval) { RequirePositive(interval, nameof(interval)); _minInterval = interval; return this; }

        /// <summary>Maximum poll interval when idle (default: 30s).</summary>
        public ResultCollectorBuilder MaxInterval(TimeSpan interval) { RequirePositive(interval, nameof(interval)); _maxInterval = interval; return this; }

        /// <summary>Wait time used by <see cref="Kick"/> to override the current backoff (default: 3s).</summary>
        public ResultCollectorBuilder KickInterval(TimeSpan interval) { RequirePositive(interval, nameof(interval)); _kickInterval = interval; return this; }

        /// <summary>Exponential backoff multiplier applied on each empty poll (default: 3.0).</summary>
        public ResultCollectorBuilder BackoffMultiplier(double multiplier)
        {
            if (multiplier <= 1.0) throw new ArgumentException("backoffMultiplier must be > 1.0", nameof(multiplier));
            _backoffMultiplier = multiplier;
            return this;
        }

        /// <summary>Handler called for each result as it streams in.</summary>
        public ResultCollectorBuilder Handler(Action<GenerationResult> handler) { _handler = handler; return this; }

        /// <summary>Optional error handler for collection failures.</summary>
        public ResultCollectorBuilder ErrorHandler(Action<Exception> handler) { _errorHandler = handler; return this; }

        /// <summary>Optional metrics listener for observability.</summary>
        public ResultCollectorBuilder MetricsListener(IMetricsListener listener) { _metricsListener = listener; return this; }

        /// <summary>Register a process-exit hook to stop polling gracefully (default: true).</summary>
        public ResultCollectorBuilder RegisterShutdownHook(bool register) { _registerShutdownHook = register; return this; }

        /// <summary>
        /// Lets the server hold a poll that finds nothing until there is a result, for at most this many
        /// seconds (alpha, contract ADR 0017; default: 0, do not wait; 25 at most). A result then arrives
        /// as soon as it is ready, with far fewer polls. With a server that does not wait, the collector
        /// backs off as it does without this.
        /// </summary>
        /// <remarks>
        /// <c>HttpClient.Timeout</c> must be longer. Every running process needs a node id of its own:
        /// two with the same one end each other's waits.
        /// </remarks>
        public ResultCollectorBuilder WaitSeconds(int seconds)
        {
            if (seconds is < 0 or > 25) throw new ArgumentException("waitSeconds must be between 0 and 25", nameof(seconds));
            _waitSeconds = seconds;
            return this;
        }

        /// <summary>Builds the <see cref="ResultCollector"/>.</summary>
        public ResultCollector Build() => new(
            _http ?? throw new InvalidOperationException("httpClient is required"),
            _tenantKey ?? throw new InvalidOperationException("tenantKey is required"),
            _batchSize,
            _minInterval,
            _maxInterval,
            _kickInterval,
            _backoffMultiplier,
            _handler ?? throw new InvalidOperationException("handler is required"),
            _errorHandler,
            _metricsListener,
            _registerShutdownHook,
            _waitSeconds);

        private static void RequirePositive(TimeSpan value, string name)
        {
            if (value <= TimeSpan.Zero) throw new ArgumentException($"{name} must be positive", name);
        }
    }
}
