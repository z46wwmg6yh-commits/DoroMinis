package com.openminis.app.codegraph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Doro fusion / code graph] Pure JVM tests for the regex symbol index. */
class CodeGraphPolicyTest {

    @Test
    fun langsAreRecognisedByExtension() {
        assertEquals("kt", CodeGraphPolicy.langOf("/a/B.kt"))
        assertEquals("py", CodeGraphPolicy.langOf("x.py"))
        assertEquals("ts", CodeGraphPolicy.langOf("src/x.tsx"))
        assertNull(CodeGraphPolicy.langOf("README.md"))
        assertNull(CodeGraphPolicy.langOf("notes.txt"))
        assertTrue(CodeGraphPolicy.shouldSkipDir("node_modules"))
        assertTrue(CodeGraphPolicy.shouldSkipDir(".git"))
        assertTrue(!CodeGraphPolicy.shouldSkipDir("src"))
    }

    @Test
    fun extractsKotlinSymbols() {
        val src = """
            package x
            object Foo {
                fun helper(a: Int): Int = a
                private suspend fun goSlow() {}
            }
            data class Bar(val x: Int)
            interface Baz
        """.trimIndent()
        val syms = CodeGraphPolicy.extract("Foo.kt", src)
        val names = syms.map { it.kind to it.name }
        assertTrue(names.contains("fun" to "helper"))
        assertTrue(names.contains("fun" to "goSlow"))
        assertTrue(names.contains("object" to "Foo"))
        assertTrue(names.contains("class" to "Bar"))
        assertTrue(names.contains("interface" to "Baz"))
        assertEquals("Foo.kt", syms[0].path)
        assertTrue(syms[0].line >= 1)
    }

    @Test
    fun extractsPythonAndGoAndJs() {
        val py = "class Calc:\n    def add(self, a):\n        pass\n"
        val pySyms = CodeGraphPolicy.extract("calc.py", py).map { it.kind to it.name }
        assertTrue(pySyms.contains("class" to "Calc"))
        assertTrue(pySyms.contains("def" to "add"))

        val go = "func (s *Server) Handle(w int) {\n}\ntype Config struct {\n}\n"
        val goSyms = CodeGraphPolicy.extract("srv.go", go).map { it.kind to it.name }
        assertTrue(goSyms.contains("func" to "Handle"))
        assertTrue(goSyms.contains("type" to "Config"))

        val js = "export function run() {\n}\nconst go = async () => {}\nclass Thing {}\n"
        val jsSyms = CodeGraphPolicy.extract("a.ts", js).map { it.kind to it.name }
        assertTrue(jsSyms.contains("function" to "run"))
        assertTrue(jsSyms.contains("class" to "Thing"))
    }

    @Test
    fun unknownExtensionYieldsNothing() {
        assertTrue(CodeGraphPolicy.extract("x.md", "fun nope() {}").isEmpty())
    }

    @Test
    fun searchMatchesNameSubstringAndLimit() {
        val syms = listOf(
            CodeGraphPolicy.Symbol("/a/A.kt", 1, "fun", "alphaOne"),
            CodeGraphPolicy.Symbol("/a/A.kt", 2, "fun", "alphaTwo"),
            CodeGraphPolicy.Symbol("/a/B.kt", 3, "fun", "beta"),
        )
        assertEquals(listOf("alphaOne", "alphaTwo"), CodeGraphPolicy.search(syms, "ALPHA").map { it.name })
        assertEquals(listOf("alphaOne"), CodeGraphPolicy.search(syms, "alpha", limit = 1).map { it.name })
        assertEquals(listOf("beta"), CodeGraphPolicy.search(syms, null, pathFilter = "b.kt").map { it.name })
        assertEquals(200, CodeGraphPolicy.clampLimit(999))
        assertEquals(1, CodeGraphPolicy.clampLimit(0))
        assertNotNull(CodeGraphPolicy.render(syms, syms.size))
    }

    @Test
    fun renderCapsOutputAndHandlesEmpty() {
        val empty = CodeGraphPolicy.render(emptyList(), 3)
        assertTrue(empty.contains("no symbols matched"))
        val many = (1..500).map { CodeGraphPolicy.Symbol("/x.kt", it, "fun", "f$it") }
        val out = CodeGraphPolicy.render(many, 1000, maxChars = 200)
        assertTrue(out.contains("500 match(es)"))
        assertTrue(out.length < 400)
    }
}
