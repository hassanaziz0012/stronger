package app.stronger

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules from past layout and keyboard bugs, enforced by scanning the sources. */
class SourceRulesTest {
    private val root = listOf("src/main/java", "app/src/main/java").map { File(it) }.first { it.isDirectory }

    private val sources = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun relative(f: File) = f.relativeTo(root).path.replace(File.separatorChar, '/')

    /** The text of the `{ ... }` or `( ... )` block that starts at the first opener at or after [from], or "" when there is none. */
    private fun blockAfter(text: String, from: Int): String {
        var i = from
        while (i < text.length && text[i] != '{' && text[i] != '(') i++
        // A call's own parentheses may close before its trailing lambda opens: take both.
        var end = i
        var depth = 0
        var opened = false
        while (end < text.length) {
            when (text[end]) {
                '{', '(' -> { depth++; opened = true }
                '}', ')' -> depth--
            }
            end++
            if (opened && depth == 0) {
                if (text.startsWith(" {", end) || text.startsWith("{", end)) continue
                break
            }
        }
        return text.substring(minOf(i, text.length), minOf(end, text.length))
    }

    @Test fun bottomSheetsWithTextFieldsUseTextInputSheet() {
        val bad = mutableListOf<String>()
        for (file in sources) {
            val path = relative(file)
            if (path == "app/stronger/ui/components/TextInputSheet.kt") continue
            val text = file.readText()
            for (m in Regex("""\bModalBottomSheet\(""").findAll(text)) {
                val line = text.substring(0, m.range.first).count { it == '\n' } + 1
                // Skip imports and mentions in comments.
                val lineText = text.lines()[line - 1].trimStart()
                if (lineText.startsWith("//") || lineText.startsWith("*") || lineText.startsWith("import ")) continue
                if (Regex("""\w*TextField\(""").containsMatchIn(blockAfter(text, m.range.last))) {
                    bad += "$path:$line: ModalBottomSheet contains a TextField; use TextInputSheet (it handles skipPartiallyExpanded and imePadding)"
                }
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    /** GitHub's builds (-PslimIcons, app/build.gradle.kts) pick icons by their import lines: a `*` finds none. */
    @Test fun iconsAreImportedByName() {
        val wildcard = Regex("""^\s*import\s+androidx\.compose\.material\.icons\.(\S+\.)?\*""")
        // Every source set, as the slimIcons task reads all of src/.
        val src = root.parentFile.parentFile
        val bad = src.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                if (wildcard.containsMatchIn(line)) "${f.relativeTo(src).path}:${i + 1}: import each icon by name, not with *" else null
            }
        }.toList()
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun swipeToDismissIsNeverInsideAnIntrinsicSizeMin() {
        val bad = sources.filter { f ->
            val text = f.readLines().filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") }.joinToString("\n")
            "SwipeToDismissBox(" in text && "IntrinsicSize.Min" in text
        }.map { "${relative(it)}: uses SwipeToDismissBox and IntrinsicSize.Min; the combination loops forever in layout and ANRs" }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
