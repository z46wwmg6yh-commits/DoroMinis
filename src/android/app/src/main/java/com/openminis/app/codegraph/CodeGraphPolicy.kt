package com.openminis.app.codegraph

/**
 * [Doro fusion / Ultra codemode family] `code_graph` — a lightweight, purely
 * local symbol index over source files, so the model can ask "where is X
 * defined" without grepping blind.
 *
 * Pure JVM (regex based, no parser, no network, no disk): callers walk the
 * files and hand the text in. Language support is best-effort for kt / java /
 * py / js / ts / go / rs / c / h / cpp / sh / swift — a regex symbol is a
 * hint, not a compiler fact.
 */
object CodeGraphPolicy {

    const val MAX_FILE_BYTES = 200_000
    const val MAX_FILES = 400
    const val MAX_SYMBOLS = 4000
    const val DEFAULT_LIMIT = 60
    const val MAX_LIMIT = 200

    data class Symbol(val path: String, val line: Int, val kind: String, val name: String)

    private val SKIP_DIRS = setOf(
        ".git", ".hg", ".svn", "node_modules", "build", "dist", "out", ".gradle",
        "__pycache__", "vendor", ".idea", ".dart_tool", "target", "Pods",
    )

    fun shouldSkipDir(name: String): Boolean = name in SKIP_DIRS

    /** Language id from file name, or null when the file is not source we index. */
    fun langOf(path: String): String? {
        val n = path.substringAfterLast('/').lowercase()
        val ext = n.substringAfterLast('.', "")
        return when (ext) {
            "kt", "kts" -> "kt"
            "java" -> "java"
            "py" -> "py"
            "js", "jsx", "mjs", "cjs" -> "js"
            "ts", "tsx" -> "ts"
            "go" -> "go"
            "rs" -> "rs"
            "c", "h" -> "c"
            "cc", "cpp", "hpp", "hh" -> "cpp"
            "sh", "bash" -> "sh"
            "swift" -> "swift"
            "rb" -> "rb"
            else -> null
        }
    }

    private val KT_FUN = Regex("^\\s*(?:private\\s+|internal\\s+|public\\s+|protected\\s+|override\\s+|suspend\\s+|inline\\s+|open\\s+|abstract\\s+|operator\\s+|tailrec\\s+)*fun\\s+(?:<[^>]+>\\s*)?(?:[A-Za-z_][\\w.<>?]*\\.)?([A-Za-z_]\\w*)\\s*\\(")
    private val KT_TYPE = Regex("^\\s*(?:(?:public|private|internal|protected|open|abstract|sealed|data|enum|inner|value|annotation|expect|actual)\\s+)*(class|interface|object|enum class)\\s+([A-Za-z_]\\w*)")
    private val JAVA_METHOD = Regex("^\\s*(?:(?:public|private|protected|static|final|synchronized|abstract|native|default|strictfp)\\s+)+[\\w<>,.?\\[\\]\\s]+\\s+([A-Za-z_]\\w*)\\s*\\([^;{]*\\)\\s*(?:throws\\s+[\\w.,\\s]+)?\\{")
    private val JAVA_TYPE = Regex("^\\s*(?:(?:public|private|protected|static|final|abstract)\\s+)*(class|interface|enum|record)\\s+([A-Za-z_]\\w*)")
    private val PY_DEF = Regex("^\\s*(?:async\\s+)?def\\s+([A-Za-z_]\\w*)\\s*\\(")
    private val PY_CLASS = Regex("^\\s*class\\s+([A-Za-z_]\\w*)")
    private val JS_FUNC = Regex("^\\s*(?:export\\s+)?(?:default\\s+)?(?:async\\s+)?function\\s+([A-Za-z_$]\\w*)\\s*\\(")
    private val JS_ARROW = Regex("^\\s*(?:export\\s+)?(?:const|let|var)\\s+([A-Za-z_$]\\w*)\\s*=\\s*(?:async\\s*)?(?:\\([^)]*\\)|[A-Za-z_$]\\w*)\\s*=>")
    private val JS_CLASS = Regex("^\\s*(?:export\\s+)?(?:default\\s+)?(?:abstract\\s+)?class\\s+([A-Za-z_$]\\w*)")
    private val TS_TYPE = Regex("^\\s*(?:export\\s+)?(?:declare\\s+)?(?:interface|type|enum)\\s+([A-Za-z_$]\\w*)")
    private val GO_FUNC = Regex("^func\\s+(?:\\([^)]*\\)\\s*)?([A-Za-z_]\\w*)\\s*\\(")
    private val GO_TYPE = Regex("^type\\s+([A-Za-z_]\\w*)\\s+(?:struct|interface)\\b")
    private val RS_FN = Regex("^\\s*(?:pub(?:\\([^)]*\\))?\\s+)?(?:async\\s+)?fn\\s+([A-Za-z_]\\w*)")
    private val RS_TYPE = Regex("^\\s*(?:pub(?:\\([^)]*\\))?\\s+)?(?:struct|enum|trait)\\s+([A-Za-z_]\\w*)")
    private val C_FUNC = Regex("^\\s*(?:[A-Za-z_][\\w\\s\\*]*\\s+)+\\**([A-Za-z_]\\w*)\\s*\\([^;]*\\)\\s*\\{?\\s*$")
    private val C_TYPE = Regex("^\\s*(?:typedef\\s+)?(?:class|struct|enum)\\s+([A-Za-z_]\\w*)")
    private val SH_FUN = Regex("^\\s*(?:function\\s+)?([A-Za-z_][\\w-]*)\\s*\\(\\)\\s*\\{")
    private val SWIFT_FUNC = Regex("^\\s*(?:public\\s+|private\\s+|internal\\s+|fileprivate\\s+|open\\s+|static\\s+|class\\s+|override\\s+|mutating\\s+)*func\\s+([A-Za-z_]\\w*)")
    private val SWIFT_TYPE = Regex("^\\s*(?:public\\s+|private\\s+|internal\\s+|open\\s+|final\\s+)*(class|struct|enum|protocol|actor)\\s+([A-Za-z_]\\w*)")
    private val RB_DEF = Regex("^\\s*def\\s+([A-Za-z_]\\w*[!?=]?)")
    private val RB_CLASS = Regex("^\\s*(?:class|module)\\s+([A-Za-z_]\\w*)")

    private fun add(out: MutableList<Symbol>, path: String, line: Int, kind: String, name: String) {
        if (name.isBlank() || name.length > 80) return
        out.add(Symbol(path, line, kind, name))
    }

    /** Extract symbols from one file's text. Lines are 1-based. */
    fun extract(path: String, text: String): List<Symbol> {
        val lang = langOf(path) ?: return emptyList()
        val out = ArrayList<Symbol>()
        val lines = text.split('\n')
        for ((i, raw) in lines.withIndex()) {
            val line = raw.trimEnd()
            if (line.isEmpty() || line.trimStart().startsWith("//") || line.trimStart().startsWith("#") && lang == "py") {
                // python comments (#) and //
                if (!(lang == "py" && line.trimStart().startsWith("#"))) continue
            }
            val n = i + 1
            when (lang) {
                "kt" -> {
                    KT_FUN.find(line)?.let { add(out, path, n, "fun", it.groupValues[1]) }
                    KT_TYPE.find(line)?.let { add(out, path, n, it.groupValues[1], it.groupValues[2]) }
                }
                "java" -> {
                    JAVA_TYPE.find(line)?.let { add(out, path, n, it.groupValues[1], it.groupValues[2]) }
                    if (JAVA_TYPE.find(line) == null) {
                        JAVA_METHOD.find(line)?.let { add(out, path, n, "method", it.groupValues[1]) }
                    }
                }
                "py" -> {
                    PY_DEF.find(line)?.let { add(out, path, n, "def", it.groupValues[1]) }
                    PY_CLASS.find(line)?.let { add(out, path, n, "class", it.groupValues[1]) }
                }
                "js", "ts" -> {
                    JS_FUNC.find(line)?.let { add(out, path, n, "function", it.groupValues[1]) }
                    JS_CLASS.find(line)?.let { add(out, path, n, "class", it.groupValues[1]) }
                    JS_ARROW.find(line)?.let { add(out, path, n, "const", it.groupValues[1]) }
                    if (lang == "ts") TS_TYPE.find(line)?.let { add(out, path, n, "type", it.groupValues[1]) }
                }
                "go" -> {
                    GO_FUNC.find(line)?.let { add(out, path, n, "func", it.groupValues[1]) }
                    GO_TYPE.find(line)?.let { add(out, path, n, "type", it.groupValues[1]) }
                }
                "rs" -> {
                    RS_FN.find(line)?.let { add(out, path, n, "fn", it.groupValues[1]) }
                    RS_TYPE.find(line)?.let { add(out, path, n, "type", it.groupValues[1]) }
                }
                "c", "cpp" -> {
                    C_TYPE.find(line)?.let { add(out, path, n, "type", it.groupValues[1]) }
                    if (C_TYPE.find(line) == null) C_FUNC.find(line)?.let { add(out, path, n, "func", it.groupValues[1]) }
                }
                "sh" -> SH_FUN.find(line)?.let { add(out, path, n, "function", it.groupValues[1]) }
                "swift" -> {
                    SWIFT_FUNC.find(line)?.let { add(out, path, n, "func", it.groupValues[1]) }
                    SWIFT_TYPE.find(line)?.let { add(out, path, n, it.groupValues[1], it.groupValues[2]) }
                }
                "rb" -> {
                    RB_DEF.find(line)?.let { add(out, path, n, "def", it.groupValues[1]) }
                    RB_CLASS.find(line)?.let { add(out, path, n, "class", it.groupValues[1]) }
                }
            }
            if (out.size >= MAX_SYMBOLS) break
        }
        return out
    }

    fun clampLimit(limit: Int?): Int = (limit ?: DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT)

    /** Case-insensitive substring match on the symbol name (or the path when query is blank). */
    fun search(symbols: List<Symbol>, query: String?, limit: Int? = null, pathFilter: String? = null): List<Symbol> {
        val q = query?.trim()?.lowercase().orEmpty()
        val pf = pathFilter?.trim()?.lowercase().orEmpty()
        val max = clampLimit(limit)
        val out = ArrayList<Symbol>()
        for (s in symbols) {
            if (pf.isNotEmpty() && !s.path.lowercase().contains(pf)) continue
            if (q.isNotEmpty() && !s.name.lowercase().contains(q)) continue
            out.add(s)
            if (out.size >= max) break
        }
        return out
    }

    /** Render as "path:line kind name" lines, capped so a tool result stays small. */
    fun render(symbols: List<Symbol>, total: Int, maxChars: Int = 6000): String {
        if (symbols.isEmpty()) return "(no symbols matched) — indexed $total symbol(s)"
        val sb = StringBuilder()
        var shown = 0
        for (s in symbols) {
            val line = "${s.path}:${s.line} ${s.kind} ${s.name}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
            shown++
        }
        val head = "${symbols.size} match(es), $shown shown (indexed $total symbol(s))\n"
        return head + sb.toString().trimEnd()
    }
}
