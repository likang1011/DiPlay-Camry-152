package com.shilapi.xcertplay.pioneer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PioneerRootSessionCommandTest {
    @Test
    fun buildsBootstrapCommandWithAndWithoutNoDex2Oat() {
        val fast = PioneerRootSession.buildBootstrapCommand(
            apkPath = "/data/app/base.apk",
            filePath = "/data/user/0/com.tencent.mm/files/root-init/a.json",
            skipDex2Oat = true,
            errPath = "/data/user/0/com.tencent.mm/files/root-init/a.err",
        )
        assertTrue(fast.contains("-Xnodex2oat "))
        assertTrue(fast.contains("-Xcompiler-option --compiler-filter=interpret-only"))
        assertTrue(fast.contains("PioneerRootSessionHelper"))
        assertTrue(fast.contains("2>'/data/user/0/com.tencent.mm/files/root-init/a.err'"))

        val fallback = PioneerRootSession.buildBootstrapCommand(
            apkPath = "/data/app/base.apk",
            filePath = "/data/user/0/com.tencent.mm/files/root-init/a.json",
            skipDex2Oat = false,
            errPath = "/data/user/0/com.tencent.mm/files/root-init/a.err",
        )
        assertFalse(fallback.contains("-Xnodex2oat"))
        assertTrue(fallback.contains("-Xcompiler-option --compiler-filter=interpret-only"))
    }

    @Test
    fun detectsOnlyExplicitUnsupportedNoDex2OatErrors() {
        assertTrue(PioneerRootSession.isUnsupportedDex2OatOption("Unrecognized option '-Xnodex2oat'"))
        assertTrue(PioneerRootSession.isUnsupportedDex2OatOption("art: unknown option -Xnodex2oat"))
        assertTrue(PioneerRootSession.isUnsupportedDex2OatOption("unsupported flag -Xnodex2oat"))
        assertFalse(PioneerRootSession.isUnsupportedDex2OatOption(""))
        assertFalse(PioneerRootSession.isUnsupportedDex2OatOption("java.lang.SecurityException: denied"))
        assertFalse(PioneerRootSession.isUnsupportedDex2OatOption("Unrecognized option '-Xother'"))
    }

    @Test
    fun statusIncludesDex2OatDiagnosticFields() {
        val diagnostics = PioneerRootSession.bootstrapDiagnostics()
        assertTrue(diagnostics.containsKey("skipDex2OatAttempted"))
        assertTrue(diagnostics.containsKey("usedDex2OatFallback"))
        assertTrue(diagnostics.containsKey("lastBootstrapDurationMs"))
    }
}
