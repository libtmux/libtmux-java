package io.github.libtmux.codegen.scala

import io.github.libtmux.codegen.catalog.FieldRow

/**
 * Generates `PaneFields`, `SessionFields`, `WindowFields` and `ClientFields` from the field catalog:
 * one `val` per row, forwarding to the Java descriptor (`Pane_.id()`, ...) the same catalog generates.
 *
 * Fields are parameterized on Scala handle types (`Pane`, `Session`, `Window`, `Client`) and use
 * `IdField`/`IndexField` for typed identifier and window-index comparisons without `.value()`.
 */
object ScalaFieldGenerator {

    private data class Owner(val name: String, val scalaHandle: String, val objectName: String)

    private val OWNERS = listOf(
        Owner("Pane", "Pane", "PaneFields"),
        Owner("Session", "Session", "SessionFields"),
        Owner("Window", "Window", "WindowFields"),
        Owner("Client", "Client", "ClientFields"),
    )

    private const val FIELDS = "_root_.io.github.libtmux.scaladsl.query.Fields"

    private val ID_FIELDS: Map<Pair<String, String>, Pair<String, String>> = mapOf(
        ("Pane" to "id") to ("PaneId" to "PaneId.formatOrString"),
        ("Session" to "id") to ("SessionId" to "SessionId.formatOrString"),
        ("Window" to "id") to ("WindowId" to "WindowId.formatOrString"),
    )

    private val INDEX_FIELDS: Map<Pair<String, String>, Pair<String, String>> = mapOf(
        ("Window" to "index") to ("WindowIndex" to "WindowIndex.toIntOrSelf"),
    )

    /** One file: the Scala handle and ID aliases imported once, then one `object ...Fields` per owner. */
    fun combinedFields(rows: List<FieldRow>): String {
        val blocks = OWNERS.joinToString("\n\n") { fieldsObject(it, rows) }
        return """
            |package io.github.libtmux.scaladsl.generated
            |
            |// Generated from field-catalog.tsv by build-logic/codegen (ScalaFieldGenerator). Not checked in.
            |
            |import io.github.libtmux.scaladsl.{
            |  Client,
            |  Pane,
            |  PaneId,
            |  Session,
            |  SessionId,
            |  Window,
            |  WindowId,
            |  WindowIndex
            |}
            |
            |$blocks
            |""".trimMargin()
    }

    private fun fieldsObject(owner: Owner, rows: List<FieldRow>): String {
        val matching = rows.filter { it.owner == owner.name }
        require(matching.isNotEmpty()) { "field-catalog.tsv has no rows for owner ${owner.name}" }
        val metamodel = "_root_.io.github.libtmux.${owner.name}_"
        val body = matching.joinToString("\n\n") { row ->
            val key = owner.name to row.name
            val doc = if (row.javadoc.isEmpty()) "" else "  /** ${ScalaOperationGenerator.translateJavadoc(row.javadoc)} */\n"
            val idSpec = ID_FIELDS[key]
            val idxSpec = INDEX_FIELDS[key]
            when {
                idSpec != null -> {
                    val (idType, format) = idSpec
                    val type = "$FIELDS.IdField[${owner.scalaHandle}, $idType]"
                    "$doc  val ${row.name}: $type =\n    new $type($metamodel.${row.name}(), $format)"
                }
                idxSpec != null -> {
                    val (idxType, toInt) = idxSpec
                    val type = "$FIELDS.IndexField[${owner.scalaHandle}, $idxType]"
                    "$doc  val ${row.name}: $type =\n    new $type($metamodel.${row.name}(), $toInt)"
                }
                else -> {
                    val type = wrapperType(row, owner.scalaHandle)
                    "$doc  val ${row.name}: $type =\n    new $type($metamodel.${row.name}())"
                }
            }
        }
        return "/** Typed fields for filtering captured ${owner.name.lowercase()} objects. */\n" +
            "object ${owner.objectName} {\n$body\n}"
    }

    private fun wrapperType(row: FieldRow, scalaOwner: String): String = when (row.kind) {
        "TEXT" -> "$FIELDS.TextField[$scalaOwner]"
        "NUMBER" -> "$FIELDS.NumberField[$scalaOwner]"
        "FLAG" -> "$FIELDS.FlagField[$scalaOwner]"
        "-" -> {
            val (kind, target) = row.relationTarget()
            when (kind) {
                "to-many" -> "$FIELDS.ToManyRef[$scalaOwner, $target]"
                else -> "$FIELDS.ToOneRef[$scalaOwner, $target]"
            }
        }
        else -> throw IllegalArgumentException("field-catalog.tsv kind must be TEXT, NUMBER, FLAG or -: ${row.kind}")
    }
}
