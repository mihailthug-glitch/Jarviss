package com.kumar.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class RemoteConfigTest {
    @Test fun rejectsUnsupportedPayloads() {
        assertNull(RemoteConfig.parse(null))
        assertNull(RemoteConfig.parse("not json"))
        assertNull(RemoteConfig.parse("""{"schema":2}"""))
        assertNull(RemoteConfig.parse("""{"schema":1,"x":"${"a".repeat(70_000)}"}"""))
        assertNotNull(RemoteConfig.parse("""{"schema":1}"""))
    }

    @Test fun parsesSchemaOneWithRemoteSections() {
        assertNotNull(RemoteConfig.parse("""{"schema":1,"revision":3,"features":{"new_profile":true},"branding":{"welcome":"Hi"}}"""))
    }

    @Test fun parsesOnlyFullHexColors() {
        assertEquals(0xFFB5122B.toInt(), KumarTheme.parseHex("#B5122B"))
        assertNull(KumarTheme.parseHex("red"))
        assertNull(KumarTheme.parseHex("#FFF"))
        assertNull(KumarTheme.parseHex(null))
    }
}
