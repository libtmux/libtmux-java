package io.github.libtmux.codegen.scala

import io.github.libtmux.codegen.catalog.FieldRow
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ScalaFieldGeneratorTest {

    private fun row(name: String, owner: String, kind: String, relation: String = "-", javadoc: String = "") =
        FieldRow(name, owner, kind, if (kind == "-") "-" else name, "3.2", relation, "x", javadoc)

    private val rows = listOf(
        row("id", "Pane", "TEXT", javadoc = "The pane id."),
        row("windows", "Session", "-", relation = "to-many:Window"),
        row("active", "Window", "FLAG"),
        row("index", "Window", "NUMBER"),
        row("width", "Client", "NUMBER"),
    )

    @Test
    fun `each row forwards to the Java descriptor with Scala handle and typed ID wrappers`() {
        val source = ScalaFieldGenerator.combinedFields(rows)
        assertTrue(
            source.contains(
                "  /** The pane id. */\n  val id: _root_.io.github.libtmux.scaladsl.query.Fields.IdField[Pane, PaneId] =\n" +
                    "    new _root_.io.github.libtmux.scaladsl.query.Fields.IdField[Pane, PaneId](_root_.io.github.libtmux.Pane_.id(), PaneId.formatOrString)"
            ),
            source,
        )
        assertTrue(source.contains("val windows: _root_.io.github.libtmux.scaladsl.query.Fields.ToManyRef[Session, Window] ="), source)
        assertTrue(source.contains("val active: _root_.io.github.libtmux.scaladsl.query.Fields.FlagField[Window] ="), source)
        assertTrue(source.contains("val index: _root_.io.github.libtmux.scaladsl.query.Fields.IndexField[Window, WindowIndex] ="), source)
        assertTrue(!source.contains("JavaPane"), source)
        assertTrue(!source.contains("def "), source)
    }

    @Test
    fun `an owner with no rows fails`() {
        assertThrows<IllegalArgumentException> { ScalaFieldGenerator.combinedFields(rows.filterNot { it.owner == "Client" }) }
    }

    @Test
    fun `field javadoc translates inline code and link tags`() {
        val withTags = rows.map {
            if (it.name == "id") it.copy(javadoc = "See {@code pane_id} and {@link #active active flag}.") else it
        }
        val source = ScalaFieldGenerator.combinedFields(withTags)
        assertTrue(!source.contains("{@"), "raw Javadoc tag left in field output:\n$source")
        assertTrue(source.contains("/** See `pane_id` and `active flag`. */"), source)
    }
}
