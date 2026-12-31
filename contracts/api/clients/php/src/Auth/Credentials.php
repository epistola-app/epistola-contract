<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Auth;

/** How requests authenticate. Asked for every request, so an implementation can issue a fresh token each time. */
interface Credentials
{
    /** The value of the `Authorization` header. */
    public function authorization(): string;
}
