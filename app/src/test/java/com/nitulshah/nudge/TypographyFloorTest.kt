package com.nitulshah.nudge

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Enforces the documented 12sp text floor (see ui/theme/Type.kt) on all app sources. */
class TypographyFloorTest {
    @Test fun noExplicitFontSizeBelow12sp() {
        val root = listOf("src/main/java", "app/src/main/java").map(::File).first { it.exists() }
        val re = Regex("""fontSize\s*=\s*(\d+(?:\.\d+)?)\.sp""")
        val bad = root.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().flatMap { (i, line) ->
                re.findAll(line).filter { it.groupValues[1].toDouble() < 12.0 }
                    .map { "${f.name}:${i + 1}: ${line.trim()}" }
            }
        }.toList()
        assertTrue("Text below the 12sp floor:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
