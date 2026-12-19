/*
 * Drishti Engines · first-party engines by contract.
 *
 * Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>.
 * All rights reserved.
 *
 * PROPRIETARY AND CONFIDENTIAL.
 *
 * This file is the confidential and proprietary property of Ashutosh Sinha.
 * Unauthorised copying, use, modification, distribution or disclosure of this
 * file, via any medium, is strictly prohibited except with the express prior
 * written permission of the copyright holder.
 *
 * See the LICENSE file in the root of this repository for the full terms.
 */
package com.ash.drishtiplatform.engines.python;

/** The python engine's own error codes (descriptor {@code codes: PYT}); the host's {@code ENG-} codes keep their meaning. */
public final class Codes {

    private Codes() {
    }

    /** The named code item is not among the approved items the session holds. */
    public static final String NOT_APPROVED = "PYT-1001";
    /** The text of an item does not hash to its approved hash. */
    public static final String HASH = "PYT-1003";
    /** The author's code failed; its own traceback is in the detail. */
    public static final String FAILED = "PYT-2001";
    /** The code is not valid for the interface (does not compile, no entry, a forbidden import). */
    public static final String INVALID = "PYT-2002";
    /** A frame is over the engine's row limit. */
    public static final String FRAME_LIMIT = "PYT-2010";
    /** A limit of the run was hit: memory, CPU time, the size of the result, groups. */
    public static final String LIMIT = "PYT-2072";
    /** The sandbox refused something the code tried (network, files outside the folder, a process, a package not approved). */
    public static final String SANDBOX = "PYT-2073";
    /** The worker's answer broke the transport's rules: the host's own code for a process that does not speak the wire. */
    public static final String PROTOCOL = "ENG-7002";
    /** The code refused the request in words (a typed ComputeError). */
    public static final String ENGINE_REFUSED = "PYT-4002";
    /** A request names an output or a parameter the engine does not have, or lacks one it needs. */
    public static final String REQUEST = "PYT-4001";
}
