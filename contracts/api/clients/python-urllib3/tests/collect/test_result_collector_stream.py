# SPDX-FileCopyrightText: Epistola Nederland B.V.
#
# SPDX-License-Identifier: EUPL-1.2

"""Tests for the collector's NDJSON read loop, against a real HTTP server.

The rest of the collector's tests exercise pure functions — murmur3, partition routing, the backoff
arithmetic, the builder's guards — and never make a request. That left ``_do_collect`` untested,
and it is where the batch is actually read: a stream that ended early handed the handler its first
result and then raised, and the ``_meta`` line that carries ``hasMore`` and the partition
assignment was never reached. A stub that returns bytes cannot show that, because the defect is in
how a live response behaves once its body is exhausted.
"""

import gzip
import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

import pytest

from epistola_client import EpistolaClientBuilder, ResultCollector

RESULTS = [
    {
        "sequence": 501,
        "requestId": "11111111-1111-4111-8111-000000000501",
        "status": "completed",
        "registry": "exchange.example.org",
        "namespace": "team-a",
        "catalogKey": "invoices",
        "version": "1.4.2",
        "templateKey": "invoice",
        "variantKey": "nl-nl",
        "cancelReason": None,
        "data": {"caseNumber": "Z-2026-0412", "amountDue": 19.99, "lines": 3, "paid": False, "note": None,
                 "citizen": {"name": "J. Jansen"}, "tags": ["objection", 1]},
        "editedFields": ["/citizen/name", "/note"],
        "context": {"caseId": "ZAAK-2026-0042", "notify.reference": "6f1c-2a90", "empty": ""},
    },
    {
        "sequence": 502,
        "requestId": "11111111-1111-4111-8111-000000000502",
        "status": "failed",
        "registry": "exchange.example.org",
        "namespace": "team-a",
        "catalogKey": "invoices",
        "version": None,
        "context": {"caseId": "ZAAK-2026-0043"},
    },
    {
        "sequence": 503,
        "requestId": "11111111-1111-4111-8111-000000000503",
        "status": "cancelled",
        "registry": "exchange.example.org",
        "namespace": "team-a",
        "catalogKey": "invoices",
        "version": "1.4.2",
        "cancelReason": "expired",
        "data": None,
        "editedFields": None,
        "context": None,
    },
]
META = {"_meta": True, "hasMore": True, "resultCount": 3, "partitions": {"total": 8, "mine": [0, 3], "hash": "murmur3"}}


def _ndjson() -> bytes:
    return ("\n".join(json.dumps(line) for line in [*RESULTS, META]) + "\n").encode("utf-8")


@pytest.fixture(params=["identity", "gzip"])
def server(request):
    """Serves one NDJSON batch, plain or gzipped — the two paths read the body differently."""
    compress = request.param == "gzip"
    body = gzip.compress(_ndjson()) if compress else _ndjson()

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            self.send_response(200)
            self.send_header("Content-Type", "application/vnd.epistola.v2+ndjson")
            if compress:
                self.send_header("Content-Encoding", "gzip")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *args):
            pass

    httpd = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{httpd.server_address[1]}"
    httpd.shutdown()


def _collector(base_url, handled):
    return (
        ResultCollector.builder()
        .api_client(EpistolaClientBuilder().base_url(f"{base_url}/api").build())
        .tenant_key("acme-corp")
        .handler(handled.append)
        .register_shutdown_hook(False)
        .build()
    )


def test_every_line_of_the_batch_is_read(server):
    handled = []

    result = _collector(server, handled).collect_once()

    assert [r.sequence for r in handled] == [501, 502, 503]
    assert result.count == 3
    # The meta line comes last, so reaching it at all is the proof the stream was read to the end.
    assert result.has_more is True


def test_the_meta_line_updates_the_partition_assignment(server):
    handled = []
    collector = _collector(server, handled)

    collector.collect_once()

    assert collector.current_partition_assignment is not None
    assert collector.current_partition_assignment.total == 8
    assert collector.current_partition_assignment.mine == [0, 3]


def test_the_batch_is_acknowledged_up_to_the_last_result_handled(server):
    handled = []
    collector = _collector(server, handled)

    collector.collect_once()

    assert collector._acknowledgement == (503, None)


def test_each_result_names_the_catalog_release_it_was_generated_from(server):
    handled = []

    _collector(server, handled).collect_once()

    first = handled[0]
    assert (first.registry, first.namespace, first.catalog_key, first.version) == (
        "exchange.example.org",
        "team-a",
        "invoices",
        "1.4.2",
    )
    # A document rendered from a draft names its catalog but no release; that is null, not an error.
    second = handled[1]
    assert (second.registry, second.namespace, second.catalog_key, second.version) == (
        "exchange.example.org",
        "team-a",
        "invoices",
        None,
    )


def test_each_status_is_the_wire_value_as_sent(server):
    handled = []

    _collector(server, handled).collect_once()

    assert [r.status for r in handled] == ["completed", "failed", "cancelled"]


def test_each_result_carries_why_it_was_cancelled(server):
    handled = []

    _collector(server, handled).collect_once()

    # Null on the wire, absent from the line, and a reason: only the cancelled one has one.
    assert [r.cancel_reason for r in handled] == [None, None, "expired"]


def test_each_result_carries_the_data_the_person_completed_as_sent(server):
    handled = []

    _collector(server, handled).collect_once()

    # Every JSON type kept as json reads it: numbers stay int and float, null stays None, nested
    # objects and arrays intact.
    assert handled[0].data == RESULTS[0]["data"]
    assert type(handled[0].data["amountDue"]) is float
    assert type(handled[0].data["lines"]) is int
    assert handled[0].edited_fields == ["/citizen/name", "/note"]
    # A line without the members (a job without a form, or an older server) and a cancelled one
    # with them null both read as None.
    assert (handled[1].data, handled[1].edited_fields) == (None, None)
    assert (handled[2].data, handled[2].edited_fields) == (None, None)


def test_each_result_carries_the_context_its_request_gave(server):
    handled = []

    _collector(server, handled).collect_once()

    # On every status, unchanged, an empty value included; an explicit null reads as None.
    assert handled[0].context == {"caseId": "ZAAK-2026-0042", "notify.reference": "6f1c-2a90", "empty": ""}
    assert handled[1].context == {"caseId": "ZAAK-2026-0043"}
    assert handled[2].context is None


def test_a_result_with_data_is_still_hashable(server):
    handled = []

    _collector(server, handled).collect_once()

    # data, edited_fields and context are a dict, a list and a dict; they are left out of the hash so
    # a result can still go in a set, as it could before they were added.
    assert len({*handled, *handled}) == 3


def test_each_result_names_its_template_and_variant_by_key(server):
    handled = []

    _collector(server, handled).collect_once()

    assert (handled[0].template_key, handled[0].variant_key) == ("invoice", "nl-nl")
    assert (handled[1].template_key, handled[1].variant_key) == (None, None)


def _error_server(status, content_type, body: bytes):
    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *args):
            pass

    httpd = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    return httpd


def test_a_problem_response_is_raised_as_a_problem_detail_exception_and_reaches_no_handler():
    from epistola_client.error.problem_detail_exception import ProblemDetailException

    problem = {
        "type": "https://epistola.app/errors/permission-denied",
        "title": "Permission Denied",
        "status": 403,
        "detail": "Insufficient permissions",
    }
    httpd = _error_server(403, "application/problem+json", json.dumps(problem).encode("utf-8"))
    handled = []
    try:
        with pytest.raises(ProblemDetailException) as raised:
            _collector(f"http://127.0.0.1:{httpd.server_address[1]}", handled).collect_once()
    finally:
        httpd.shutdown()

    assert raised.value.status == 403
    assert raised.value.problem.detail == "Insufficient permissions"
    assert handled == []


def test_an_error_response_that_is_not_a_problem_is_raised_as_an_api_exception_with_its_status():
    from epistola_client_generated.exceptions import ApiException

    httpd = _error_server(503, "text/html", b"<html>maintenance</html>")
    handled = []
    try:
        with pytest.raises(ApiException) as raised:
            _collector(f"http://127.0.0.1:{httpd.server_address[1]}", handled).collect_once()
    finally:
        httpd.shutdown()

    assert raised.value.status == 503
    assert handled == []
