<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

// The other end of the transport tests: PHP's own web server runs this for every request.

if ($_SERVER['REQUEST_URI'] === '/redirect') {
    header('Location: /elsewhere', true, 302);

    return;
}
if ($_SERVER['REQUEST_URI'] === '/large') {
    for ($i = 0; $i < 32; $i++) {
        echo str_repeat('x', 1024 * 1024);
    }

    return;
}
if ($_SERVER['REQUEST_URI'] === '/form') {
    // As PHP itself reads a form: an independent judge of what the client writes.
    echo json_encode(['fields' => $_POST, 'files' => array_map(static fn (array $file): array => [
        'name' => $file['name'],
        'type' => $file['type'],
        'sha256' => hash_file('sha256', $file['tmp_name']),
    ], $_FILES)]);

    return;
}
if ($_SERVER['REQUEST_URI'] === '/cut-off') {
    header('Content-Length: 100');
    echo 'short';

    return;
}
if ($_SERVER['REQUEST_URI'] === '/cut-off-chunk') {
    // Without a length, only the missing last chunk tells that this is not all.
    header('Transfer-Encoding: chunked');
    echo "5\r\nshort\r\n";

    return;
}
if ($_SERVER['REQUEST_URI'] === '/silent') {
    sleep(3);

    return;
}
http_response_code($_SERVER['REQUEST_URI'] === '/missing' ? 404 : 200);
header('X-Twice: a');
header('X-Twice: b', false);
echo json_encode(['method' => $_SERVER['REQUEST_METHOD'], 'uri' => $_SERVER['REQUEST_URI'], 'headers' => array_change_key_case(getallheaders()), 'body' => file_get_contents('php://input')]);
