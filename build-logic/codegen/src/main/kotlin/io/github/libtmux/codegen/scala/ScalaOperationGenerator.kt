package io.github.libtmux.codegen.scala

import io.github.libtmux.codegen.catalog.Catalog
import io.github.libtmux.codegen.catalog.CatalogOperation
import io.github.libtmux.codegen.catalog.CatalogParameter

/**
 * Turns catalogued operations into Scala 3 source, by string template: the direct-style extension
 * methods of `libtmux-scala` and the per-operation forwards of `libtmux-scala-cats`.
 *
 * Only `CAPTURED`, `READ` and `MUTATION` operations are generated. `WAIT`, `STREAM` and `LIFECYCLE`
 * need bespoke cancellation or resource scoping, so they are written by hand; so are `Batch`,
 * `CommandChain`, `Channel`, and the capacity-reserving variants, whose replay and wait semantics
 * belong in handwritten types.
 *
 * The type mapping covers primitives, `String`, `Duration`, `Optional`/`OptionalInt`/`OptionalLong`,
 * `List`, `Set`, `Map`, varargs `String...`, `FilterExpr` (mapped to `Expr[ScalaHandle]`), the wrapped
 * handles (`Server`/`Session`/`Window`/`Pane`/`Client` and all nine subsystems on both facades), and
 * every value mirror in [VALUE_MIRRORS] (including specs, configs, endpoints, and `PaneStart`).
 * Mutable Java `Spec.Builder` `Consumer` overloads and `Server.toBuilder` are intentionally omitted.
 * Only types in [PASSTHROUGH_TYPES] pass through unconverted; any other unmapped type fails codegen.
 */
object ScalaOperationGenerator {

    /** Which facade a signature is generated for. */
    enum class Target { DIRECT, CATS }

    /** The catalog kinds this generator emits; the rest are handwritten. */
    val GENERATABLE_KINDS: Set<String> = setOf("CAPTURED", "READ", "MUTATION")

    private val KNOWN_KINDS = setOf("CAPTURED", "READ", "MUTATION", "WAIT", "STREAM", "LIFECYCLE")

    private const val SERVER = "io.github.libtmux.Server"

    /** Owners with a `direct.X` opaque counterpart, wrapped identically on both facades. */
    private val DIRECT_WRAPPED_HANDLES = setOf(
        SERVER,
        "io.github.libtmux.Session",
        "io.github.libtmux.Window",
        "io.github.libtmux.Pane",
        "io.github.libtmux.Client",
    )

    /**
     * Subsystem owners wrapped on both facades (`direct.X` opaque wrapper in `libtmux-scala`,
     * effect-suspending class in `libtmux-scala-cats`). Cats holds the Java handle directly so
     * generated forwards bypass direct-style extension resolution.
     */
    private val SUBSYSTEM_HANDLES = setOf(
        "io.github.libtmux.Hooks",
        "io.github.libtmux.Options",
        "io.github.libtmux.Shell",
        "io.github.libtmux.Commands",
        "io.github.libtmux.Buffers",
        "io.github.libtmux.Environment",
        "io.github.libtmux.MessageLog",
        "io.github.libtmux.Prompt",
        "io.github.libtmux.Keys",
    )

    private val ALL_WRAPPED_HANDLES = DIRECT_WRAPPED_HANDLES + SUBSYSTEM_HANDLES

    /**
     * Java IDs, enums, and value records that have zero-cost opaque mirrors in
     * `io.github.libtmux.scaladsl` (`Values.scala`, `Enums.scala`, `Snapshots.scala`, and
     * `ControlValues.scala`). Mapping them ensures Scala callers
     * get companion-scoped `CanEqual` and native `Option`/`Vector` accessors with no leaks.
     */
    private val VALUE_MIRRORS = mapOf(
        "io.github.libtmux.PaneId" to "PaneId",
        "io.github.libtmux.SessionId" to "SessionId",
        "io.github.libtmux.WindowId" to "WindowId",
        "io.github.libtmux.WindowIndex" to "WindowIndex",
        "io.github.libtmux.Dimensions" to "Dimensions",
        "io.github.libtmux.PanePosition" to "PanePosition",
        "io.github.libtmux.PaneEdges" to "PaneEdges",
        "io.github.libtmux.BufferInfo" to "BufferInfo",
        "io.github.libtmux.TmuxVersion" to "TmuxVersion",
        "io.github.libtmux.WindowLayout" to "WindowLayout",
        "io.github.libtmux.Direction" to "Direction",
        "io.github.libtmux.Layout" to "Layout",
        "io.github.libtmux.PaneMode" to "PaneMode",
        "io.github.libtmux.SplitDirection" to "SplitDirection",
        "io.github.libtmux.TextOutcome" to "TextOutcome",
        "io.github.libtmux.WakeReason" to "WakeReason",
        "io.github.libtmux.WindowPlacement" to "WindowPlacement",
        "io.github.libtmux.batch.OperationOutcome" to "OperationOutcome",
        "io.github.libtmux.transport.DispatchOutcome" to "DispatchOutcome",
        "io.github.libtmux.transport.Idempotence" to "Idempotence",
        "io.github.libtmux.ServerIdentity" to "ServerIdentity",
        "io.github.libtmux.snapshot.WindowContext" to "WindowContext",
        "io.github.libtmux.snapshot.PaneState" to "PaneState",
        "io.github.libtmux.snapshot.WindowState" to "WindowState",
        "io.github.libtmux.snapshot.SessionState" to "SessionState",
        "io.github.libtmux.snapshot.ClientState" to "ClientState",
        "io.github.libtmux.snapshot.ServerSnapshot" to "ServerSnapshot",
        "io.github.libtmux.ClientAttachment" to "ClientAttachment",
        "io.github.libtmux.transport.CommandResult" to "CommandResult",
        "io.github.libtmux.batch.OperationResult" to "OperationResult",
        "io.github.libtmux.batch.BatchResult" to "BatchResult",
        "io.github.libtmux.PaneRun" to "PaneRun",
        "io.github.libtmux.TextWait" to "TextWait",
        "io.github.libtmux.control.ControlReply" to "ControlReply",
        "io.github.libtmux.control.PaneOutput" to "PaneOutput",
        "io.github.libtmux.control.ControlEvent" to "ControlEvent",
        "io.github.libtmux.CapturedServer" to "CapturedServer",
        "io.github.libtmux.CaptureSpec" to "CaptureSpec",
        "io.github.libtmux.SessionSpec" to "SessionSpec",
        "io.github.libtmux.SplitSpec" to "SplitSpec",
        "io.github.libtmux.WindowSpec" to "WindowSpec",
        "io.github.libtmux.ServerConfig" to "ServerConfig",
        "io.github.libtmux.ServerLaunch" to "ServerLaunch",
        "io.github.libtmux.ServerEndpoint" to "ServerEndpoint",
        "io.github.libtmux.PaneStart" to "PaneStart",
    )

    /** Java types explicitly allowed to cross the generated boundary unconverted. */
    private val PASSTHROUGH_TYPES = setOf(
        // Java OptionKey ops (plus Pane, Server, and Window overrides) are
        // handwritten in HANDWRITTEN_OVERRIDES (Subsystems, Pane, Server, Window).
        "io.github.libtmux.OptionKey",
        "java.nio.file.Path",
        "java.lang.Throwable",
    )

    /** Value mirrors carrying live handle references that must stay wrapped in `F[_]` on Cats. */
    private val CATS_EFFECT_MIRRORS = setOf(
        "io.github.libtmux.CapturedServer",
        "io.github.libtmux.ClientAttachment",
    )

    private const val PANE = "io.github.libtmux.Pane"

    private val HANDWRITTEN_OPS: Map<String, Set<String>> = mapOf(
        SERVER to setOf(
            "batch",
            "batchReservingCapacity",
            "chain",
            "chainReservingCapacity",
            "channel",
            "cmd",
            // Omitted to avoid leaking mutable Java Server.Builder; use within(...) or asJava.toBuilder().
            "toBuilder",
        ),
        PANE to setOf("batch"),
    )

    private const val HEADER =
        "// Generated from the operation catalog by build-logic/codegen (ScalaOperationGenerator). Not checked in."

    /**
     * How one Java type crosses the boundary: the Scala type a signature spells, and how to convert a
     * value each way given the expression that produces it.
     */
    class Mapped(val scalaType: String, val toScala: (String) -> String, val toJava: (String) -> String)

    /**
     * Maps [type] for [target]. [owner] is the enclosing operation's owner, needed because a Cats
     * wrap goes through `self` when `self` is the `Server[F]`, and `self.server` otherwise.
     */
    fun mapType(type: JavaTypeSpelling, target: Target, owner: String, forParameter: Boolean = false): Mapped = when (type) {
        is JavaTypeSpelling.Primitive -> Mapped(primitiveScala(type.name), { it }, { it })
        is JavaTypeSpelling.Named -> mapNamed(type, target, owner, forParameter)
        is JavaTypeSpelling.ArrayOf -> {
            val elem = mapType(type.element, target, owner, forParameter)
            val scalaCol = if (forParameter) "Seq" else "Vector"
            val classTag = if (type.element is JavaTypeSpelling.Primitive) {
                "_root_.scala.reflect.ClassTag.${elem.scalaType}"
            } else {
                val javaElem = (type.element as JavaTypeSpelling.Named).fqn
                "_root_.scala.reflect.ClassTag(classOf[$javaElem])"
            }
            Mapped(
                "$scalaCol[${elem.scalaType}]",
                { j -> if (elem.toScala("e") == "e") "$j.toVector" else "$j.iterator.map(e => ${elem.toScala("e")}).toVector" },
                { s -> if (elem.toJava("e") == "e") "$s.toArray(using $classTag)" else "$s.map(e => ${elem.toJava("e")}).toArray(using $classTag)" },
            )
        }
    }

    private fun mapNamed(
        type: JavaTypeSpelling.Named,
        target: Target,
        owner: String,
        forParameter: Boolean = false,
    ): Mapped {
        val args = type.arguments
        val handles = ALL_WRAPPED_HANDLES
        return when (type.fqn) {
            "java.lang.String" -> Mapped("String", { it }, { it })
            "java.time.Duration" -> Mapped(
                "scala.concurrent.duration.FiniteDuration",
                { j -> "_root_.scala.jdk.DurationConverters.JavaDurationOps($j).toScala" },
                { s -> "_root_.scala.jdk.DurationConverters.ScalaDurationOps($s).toJava" },
            )
            "java.util.OptionalInt" -> Mapped(
                "Option[Int]",
                { j -> "_root_.scala.jdk.OptionConverters.RichOptionalInt($j).toScala" },
                { s -> "_root_.scala.jdk.OptionConverters.RichOption($s).toJavaPrimitive" },
            )
            "java.util.OptionalLong" -> Mapped(
                "Option[Long]",
                { j -> "_root_.scala.jdk.OptionConverters.RichOptionalLong($j).toScala" },
                { s -> "_root_.scala.jdk.OptionConverters.RichOption($s).toJavaPrimitive" },
            )
            // java.lang.Boolean, not scala.Boolean: the wire type is a Java reference type, but every
            // Scala-facing signature spells it Boolean, matching the primitive; booleanValue()/valueOf
            // convert explicitly rather than leaning on Scala's boxing inference to find it.
            "java.lang.Boolean" -> Mapped(
                "Boolean",
                { j -> "$j.booleanValue()" },
                { s -> "_root_.java.lang.Boolean.valueOf($s)" },
            )
            "java.lang.Integer" -> Mapped(
                "Int",
                { j -> "$j.intValue()" },
                { s -> "_root_.java.lang.Integer.valueOf($s)" },
            )
            "java.lang.Long" -> Mapped(
                "Long",
                { j -> "$j.longValue()" },
                { s -> "_root_.java.lang.Long.valueOf($s)" },
            )
            "java.lang.Short" -> Mapped(
                "Short",
                { j -> "$j.shortValue()" },
                { s -> "_root_.java.lang.Short.valueOf($s)" },
            )
            "java.lang.Byte" -> Mapped(
                "Byte",
                { j -> "$j.byteValue()" },
                { s -> "_root_.java.lang.Byte.valueOf($s)" },
            )
            "java.lang.Character" -> Mapped(
                "Char",
                { j -> "$j.charValue()" },
                { s -> "_root_.java.lang.Character.valueOf($s)" },
            )
            "java.lang.Float" -> Mapped(
                "Float",
                { j -> "$j.floatValue()" },
                { s -> "_root_.java.lang.Float.valueOf($s)" },
            )
            "java.lang.Double" -> Mapped(
                "Double",
                { j -> "$j.doubleValue()" },
                { s -> "_root_.java.lang.Double.valueOf($s)" },
            )
            // A fresh lambda literal, not the bare value: Scala's SAM conversion to Runnable applies to
            // a literal at the argument position, not to an already-built () => Unit value.
            "java.lang.Runnable" -> Mapped("() => Unit", { j -> "() => $j.run()" }, { s -> "(() => $s())" })
            "java.util.Optional" -> container(
                args.single(), target, owner,
                scalaType = { "Option[$it]" },
                toScalaPassthrough = { j -> "_root_.scala.jdk.OptionConverters.RichOptional($j).toScala" },
                toScalaMapped = { j, v -> "_root_.scala.jdk.OptionConverters.RichOptional($j).toScala.map(v => $v)" },
                toJavaPassthrough = { s -> "_root_.scala.jdk.OptionConverters.RichOption($s).toJava" },
                toJavaMapped = { s, v -> "_root_.scala.jdk.OptionConverters.RichOption($s.map(v => $v)).toJava" },
                forParameter = forParameter,
            )
            "java.util.List" -> container(
                args.single(), target, owner,
                scalaType = { if (forParameter) "Seq[$it]" else "Vector[$it]" },
                toScalaPassthrough = { j -> "_root_.scala.jdk.CollectionConverters.ListHasAsScala($j).asScala.toVector" },
                toScalaMapped = { j, v ->
                    "_root_.scala.jdk.CollectionConverters.ListHasAsScala($j).asScala.iterator.map(v => $v).toVector"
                },
                toJavaPassthrough = { s -> "_root_.scala.jdk.CollectionConverters.SeqHasAsJava($s).asJava" },
                toJavaMapped = { s, v -> "_root_.scala.jdk.CollectionConverters.SeqHasAsJava($s.map(v => $v)).asJava" },
                forParameter = forParameter,
            )
            "java.util.Set" -> container(
                args.single(), target, owner,
                scalaType = { "Set[$it]" },
                toScalaPassthrough = { j -> "_root_.scala.jdk.CollectionConverters.SetHasAsScala($j).asScala.toSet" },
                toScalaMapped = { j, v ->
                    "_root_.scala.jdk.CollectionConverters.SetHasAsScala($j).asScala.iterator.map(v => $v).toSet"
                },
                toJavaPassthrough = { s -> "_root_.scala.jdk.CollectionConverters.SetHasAsJava($s).asJava" },
                toJavaMapped = { s, v -> "_root_.scala.jdk.CollectionConverters.SetHasAsJava($s.map(v => $v)).asJava" },
                forParameter = forParameter,
            )
            "java.util.Map" -> mapOf(args, target, owner, forParameter)
            "io.github.libtmux.query.FilterExpr" -> {
                val rawJava = fqnOf(args.single())
                val scalaTarget = if (rawJava in DIRECT_WRAPPED_HANDLES) {
                    "io.github.libtmux.scaladsl.${simpleNameOf(rawJava)}"
                } else {
                    rawJava
                }
                Mapped(
                    "io.github.libtmux.scaladsl.query.Expr[$scalaTarget]",
                    { j -> "io.github.libtmux.scaladsl.query.Expr.unsafeWrap($j)" },
                    { s -> "$s.asJava" },
                )
            }
            in handles -> handle(type.fqn, target, owner)
            in VALUE_MIRRORS -> {
                val mirror = VALUE_MIRRORS.getValue(type.fqn)
                if (target == Target.CATS && type.fqn in CATS_EFFECT_MIRRORS) {
                    val receiver = if (owner == SERVER) "self" else "self.server"
                    Mapped(
                        "$mirror[F]",
                        { j -> "new $mirror($j, $receiver)" },
                        { s -> "$s.asJava" },
                    )
                } else {
                    val qualified = "io.github.libtmux.scaladsl.$mirror"
                    Mapped(
                        qualified,
                        { j -> "$qualified.wrap($j)" },
                        { s -> "$s.asJava" },
                    )
                }
            }
            else -> {
                require(args.isEmpty() && type.fqn in PASSTHROUGH_TYPES) {
                    "ScalaOperationGenerator has no mapping for '$type'"
                }
                Mapped(type.fqn, { it }, { it })
            }
        }
    }

    private fun container(
        inner: JavaTypeSpelling,
        target: Target,
        owner: String,
        scalaType: (String) -> String,
        toScalaPassthrough: (String) -> String,
        toScalaMapped: (String, String) -> String,
        toJavaPassthrough: (String) -> String,
        toJavaMapped: (String, String) -> String,
        forParameter: Boolean = false,
    ): Mapped {
        val element = mapType(inner, target, owner, forParameter)
        val passthrough = isPassthrough(inner)
        return Mapped(
            scalaType(element.scalaType),
            { j -> if (passthrough) toScalaPassthrough(j) else toScalaMapped(j, element.toScala("v")) },
            { s -> if (passthrough) toJavaPassthrough(s) else toJavaMapped(s, element.toJava("v")) },
        )
    }

    private fun mapOf(args: List<JavaTypeSpelling>, target: Target, owner: String, forParameter: Boolean = false): Mapped {
        require(args.size == 2) { "java.util.Map needs two type arguments, found $args" }
        val (key, value) = args
        val keyMapped = mapType(key, target, owner, forParameter)
        val valueMapped = mapType(value, target, owner, forParameter)
        val keyPass = isPassthrough(key)
        val valuePass = isPassthrough(value)
        val scalaMapType = if (forParameter) "Map" else "_root_.scala.collection.immutable.VectorMap"
        return Mapped(
            "$scalaMapType[${keyMapped.scalaType}, ${valueMapped.scalaType}]",
            { j ->
                if (keyPass && valuePass) {
                    "_root_.scala.collection.immutable.VectorMap.from(_root_.scala.jdk.CollectionConverters.MapHasAsScala($j).asScala)"
                } else {
                    val kExpr = if (keyPass) "k" else keyMapped.toScala("k")
                    val vExpr = if (valuePass) "v" else valueMapped.toScala("v")
                    "_root_.scala.collection.immutable.VectorMap.from(_root_.scala.jdk.CollectionConverters.MapHasAsScala($j)" +
                        ".asScala.iterator.map((k, v) => $kExpr -> $vExpr))"
                }
            },
            { s ->
                if (keyPass && valuePass) {
                    "_root_.scala.jdk.CollectionConverters.MapHasAsJava($s).asJava"
                } else {
                    val kExpr = if (keyPass) "k" else keyMapped.toJava("k")
                    val vExpr = if (valuePass) "v" else valueMapped.toJava("v")
                    "_root_.scala.jdk.CollectionConverters.MapHasAsJava($s.map((k, v) => $kExpr -> $vExpr)).asJava"
                }
            },
        )
    }

    private fun handle(fqn: String, target: Target, owner: String): Mapped {
        val simple = simpleNameOf(fqn)
        return when {
            target == Target.DIRECT -> Mapped(simple, { j -> "$simple.wrap($j)" }, { s -> "$s.asJava" })
            // Every non-Server handle already carries the Server[F] it was captured through (its own
            // `server` field), and Java's Session.server() and friends answer exactly that object, so
            // this reuses the held reference and never makes the Java call.
            simple == "Server" && owner != SERVER ->
                Mapped("Server[F]", { "self.server" }, { s -> "$s.underlying.asJava" })
            // No direct-style counterpart to wrap through: the Cats class holds the raw Java handle
            // itself (see SUBSYSTEM_HANDLES), constructed directly since its constructor is
            // package-private to `catseffect`, the package every generated file lives in.
            fqn in SUBSYSTEM_HANDLES -> {
                val receiver = if (owner == SERVER) "self" else "self.server"
                Mapped("$simple[F]", { j -> "new $simple($j, $receiver)" }, { s -> "$s.asJava" })
            }
            else -> {
                val receiver = if (owner == SERVER) "self" else "self.server"
                // Qualified: an unqualified name in the Cats package would resolve to that module's own
                // same-named class, which has no wrap.
                Mapped(
                    "$simple[F]",
                    { j -> "$receiver.${decapitalize(simple)}(io.github.libtmux.scaladsl.$simple.wrap($j))" },
                    { s -> "$s.underlying.asJava" },
                )
            }
        }
    }

    /** Java reference types represented identically in Scala with no element conversion. */
    private val SCALA_UNCHANGED_JAVA_TYPES = setOf(
        "java.lang.String",
    )

    /** Whether [type] needs no per-element conversion inside a container. */
    private fun isPassthrough(type: JavaTypeSpelling): Boolean = when (type) {
        is JavaTypeSpelling.Primitive -> true
        is JavaTypeSpelling.ArrayOf -> false
        is JavaTypeSpelling.Named ->
            type.arguments.isEmpty() &&
                (type.fqn in PASSTHROUGH_TYPES || type.fqn in SCALA_UNCHANGED_JAVA_TYPES)
    }

    private fun primitiveScala(name: String): String = when (name) {
        "int" -> "Int"
        "long" -> "Long"
        "short" -> "Short"
        "byte" -> "Byte"
        "char" -> "Char"
        "boolean" -> "Boolean"
        "float" -> "Float"
        "double" -> "Double"
        "void" -> "Unit"
        else -> error("unknown primitive '$name'")
    }

    private fun fqnOf(type: JavaTypeSpelling): String =
        (type as? JavaTypeSpelling.Named)?.fqn ?: error("expected a named type, found $type")

    private fun simpleNameOf(fqn: String): String = fqn.substring(fqn.lastIndexOf('.') + 1)

    private fun decapitalize(name: String): String = name.replaceFirstChar { it.lowercaseChar() }

    private fun requireWrappable(owner: String): String {
        require(owner in ALL_WRAPPED_HANDLES) { "'$owner' is not a wrappable handle" }
        return simpleNameOf(owner)
    }

    /** One parameter's signature fragment, and its Java argument expression at the call site. */
    private fun parameter(p: CatalogParameter, isLast: Boolean, varargs: Boolean, target: Target, owner: String): Pair<String, String> {
        val parsed = JavaTypeSpelling.parse(p.type)
        if (isLast && varargs) {
            val elemType = if (parsed is JavaTypeSpelling.ArrayOf) parsed.element else parsed
            val elem = mapType(elemType, target, owner, forParameter = true)
            val javaArg = if (elem.toJava("e") == "e") "${p.name}*" else "${p.name}.map(e => ${elem.toJava("e")})*"
            return "${p.name}: ${elem.scalaType}*" to javaArg
        }
        val mapped = mapType(parsed, target, owner, forParameter = true)
        return "${p.name}: ${mapped.scalaType}" to mapped.toJava(p.name)
    }

    private data class Signature(val params: String, val javaArgs: String, val returnType: String)

    private fun signature(op: CatalogOperation, target: Target): Signature {
        val params = op.parameters.mapIndexed { index, p ->
            parameter(p, index == op.parameters.lastIndex, op.varargs, target, op.owner)
        }
        return Signature(
            params.joinToString(", ") { it.first },
            params.joinToString(", ") { it.second },
            mapType(JavaTypeSpelling.parse(op.returns.type), target, op.owner).scalaType,
        )
    }

    private val MIRRORED_SIMPLE_NAMES: Set<String> = VALUE_MIRRORS.values.toSet()

    /**
     * Converts Javadoc inline tags (`{@code ...}`, `{@link target label}`) into Scaladoc-safe
     * Markdown. Same-owner `#member` references in [ownerMembers] and mirrored value-type
     * `Type#member` references become clickable `[[...]]` Scaladoc links; everything else falls
     * back to inline code spans with empty trailing `()` stripped from auto-derived labels.
     */
    internal fun translateJavadoc(
        raw: String,
        target: Target? = null,
        ownerSimple: String? = null,
        ownerMembers: Set<String> = emptySet(),
        zeroArgNoParens: Set<String> = emptySet(),
    ): String {
        val codeTag = Regex("""\{@code\s+([^}]*)\}""")
        val linkTag = Regex("""\{@link(?:plain)?\s+([^}]*)\}""")
        val facadePkg = when (target) {
            Target.CATS -> "io.github.libtmux.scaladsl.catseffect"
            Target.DIRECT -> "io.github.libtmux.scaladsl"
            null -> "io.github.libtmux.scaladsl"
        }
        var out = raw.replace(codeTag) { "`${it.groupValues[1].trim()}`" }
        out = out.replace(linkTag) { match ->
            val inner = match.groupValues[1].trim()
            val labelStart = findFirstSpaceOutsideParens(inner)
            val linkRef = if (labelStart >= 0) inner.substring(0, labelStart).trim() else inner
            val explicitLabel = if (labelStart >= 0) inner.substring(labelStart).trim() else null
            val rawLabel = when (linkRef) {
                "SplitSpec.Builder#keepOnExit", "SplitSpec.Builder.keepOnExit" -> "SplitSpec.keepOnExit"
                "SplitSpec.Builder#running", "SplitSpec.Builder.running" -> "SplitSpec.start"
                else -> linkRef.replace(".Builder#", ".").replace(".Builder.", ".").replace('#', '.').removePrefix(".")
            }
            when {
                linkRef.startsWith("#") -> {
                    val member = linkRef.removePrefix("#").substringBefore('(').trim()
                    val defaultLabel = if (member in zeroArgNoParens) rawLabel.removeSuffix("()") else rawLabel
                    val displayLabel = explicitLabel ?: defaultLabel
                    if (member in ownerMembers && ownerSimple != null) {
                        "[[$facadePkg.$ownerSimple.$member $displayLabel]]"
                    } else {
                        "`$displayLabel`"
                    }
                }
                '#' in linkRef -> {
                    val typeName = linkRef.substringBefore('#').trim()
                    val member = linkRef.substringAfter('#').substringBefore('(').trim()
                    if (typeName in MIRRORED_SIMPLE_NAMES && member.isNotEmpty()) {
                        val displayLabel = explicitLabel ?: rawLabel.removeSuffix("()")
                        "[[io.github.libtmux.scaladsl.$typeName.$member $displayLabel]]"
                    } else {
                        val displayLabel = explicitLabel ?: rawLabel
                        "`$displayLabel`"
                    }
                }
                else -> {
                    val displayLabel = explicitLabel ?: rawLabel
                    "`$displayLabel`"
                }
            }
        }
        return out
    }

    private fun findFirstSpaceOutsideParens(text: String): Int {
        var depth = 0
        for (i in text.indices) {
            when (text[i]) {
                '(' -> depth++
                ')' -> if (depth > 0) depth--
                ' ', '\t', '\n' -> if (depth == 0) return i
            }
        }
        return -1
    }

    private fun scaladoc(
        op: CatalogOperation,
        zeroArgNoParens: Set<String> = emptySet(),
        target: Target? = null,
        ownerSimple: String? = null,
        ownerMembers: Set<String> = emptySet(),
    ): String {
        if (op.summary.isEmpty() && op.throws.isEmpty()) return ""
        val docLines = mutableListOf<String>()
        if (op.summary.isNotEmpty()) {
            var translated = translateJavadoc(op.summary, target, ownerSimple, ownerMembers, zeroArgNoParens)
            if (zeroArgNoParens.isNotEmpty()) {
                translated = Regex("""`([a-zA-Z0-9_]+)\(\)`""").replace(translated) { match ->
                    val name = match.groupValues[1]
                    if (name in zeroArgNoParens) "`$name`" else match.value
                }
            }
            docLines.addAll(translated.replace("\r\n", "\n").split("\n"))
        }
        val inEffect = target == Target.CATS
        val addServerClosed =
            inEffect && op.kind != "CAPTURED" &&
                "io.github.libtmux.exception.ServerClosedException" !in op.throws
        if (op.throws.isNotEmpty() || addServerClosed) {
            if (docLines.isNotEmpty()) docLines.add("")
            op.throws.forEach { (exc, desc) ->
                val cleanDesc = translateJavadoc(desc, target, ownerSimple, ownerMembers, zeroArgNoParens)
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                val scaladocExc = if (exc == "io.github.libtmux.exception.CardinalityException.MultipleMatches") {
                    "io.github.libtmux.exception.CardinalityException"
                } else {
                    exc
                }
                val note = if (scaladocExc != exc) "`MultipleMatches`: " else ""
                val effectPrefix = if (inEffect) "raised in `F`" else ""
                val detail = listOf(effectPrefix, "$note$cleanDesc".trim())
                    .filter { it.isNotEmpty() }
                    .joinToString(" — ")
                if (detail.isEmpty()) {
                    docLines.add("@throws $scaladocExc")
                } else {
                    docLines.add("@throws $scaladocExc")
                    docLines.add("  $detail")
                }
            }
            if (addServerClosed) {
                docLines.add("@throws io.github.libtmux.exception.ServerClosedException")
                docLines.add("  raised in `F` — if the server scope is closed")
            }
        }
        return if (docLines.size == 1) {
            "    /** ${docLines[0]} */\n"
        } else {
            val head = "    /** ${docLines.first()}\n"
            val rest = docLines.drop(1).joinToString("\n") { line ->
                if (line.isBlank()) "      *" else "      * $line"
            }
            "$head$rest\n      */\n"
        }
    }

    /**
     * A pure, zero-argument operation reads as a property (`def windows: Vector[Window]`); one that
     * reaches tmux keeps its parens even with no arguments, by Scala's convention for a
     * side-effecting nullary call.
     */
    private fun parenthesized(op: CatalogOperation, params: String): String =
        if (params.isEmpty() && op.kind == "CAPTURED") "" else "($params)"

    private fun targetNameAnnotation(op: CatalogOperation, operations: List<CatalogOperation>): String {
        val collidesWithVarargs = !op.varargs &&
            op.parameters.lastOrNull()?.type?.startsWith("java.util.List<") == true &&
            operations.any { it.name == op.name && it.varargs && it.parameters.size == op.parameters.size }
        return if (collidesWithVarargs) "    @_root_.scala.annotation.targetName(\"${op.name}Seq\")\n" else ""
    }

    /**
     * Emits a varargs convenience overload for any generated operation whose final parameter is
     * `java.util.List<java.lang.String>` with no sibling varargs overload of the same arity.
     *
     * When a `(prefix..., String)` sibling already exists (as on `Hooks.set`/`append`), the
     * convenience overload requires at least two words (`first: String, second: String, rest: String*`)
     * so 2-arg calls remain unambiguously `(event, rawLine)`. Because the varargs overload has
     * strictly higher arity than the `Seq[String]` method, JVM descriptors do not collide.
     */
    private fun varargsConvenienceOverload(
        op: CatalogOperation,
        allOperations: List<CatalogOperation>,
        target: Target,
        returnType: String,
        noParens: Set<String>,
        ownerSimple: String,
        ownerMembers: Set<String>,
    ): String? {
        if (op.varargs) return null
        val last = op.parameters.lastOrNull() ?: return null
        if (last.type != "java.util.List<java.lang.String>") return null
        val hasVarargsSibling = allOperations.any {
            it.name == op.name && it.varargs && it.parameters.size == op.parameters.size
        }
        if (hasVarargsSibling) return null
        val prefix = op.parameters.dropLast(1)
        val hasStringSibling = allOperations.any { sibling ->
            sibling !== op &&
                sibling.name == op.name &&
                !sibling.varargs &&
                sibling.parameters.size == op.parameters.size &&
                sibling.parameters.dropLast(1).map { it.type } == prefix.map { it.type } &&
                sibling.parameters.last().type == "java.lang.String"
        }
        val prefixParams = prefix.map { p ->
            val mapped = mapType(JavaTypeSpelling.parse(p.type), target, op.owner, forParameter = true)
            "${p.name}: ${mapped.scalaType}"
        }
        val prefixArgs = prefix.map { it.name }
        val (extraParams, seqExpr) = if (hasStringSibling) {
            listOf("first: String", "second: String", "rest: String*") to "first +: second +: rest"
        } else {
            listOf("first: String", "rest: String*") to "first +: rest"
        }
        val params = (prefixParams + extraParams).joinToString(", ")
        val delegateArgs = (prefixArgs + seqExpr).joinToString(", ")
        val doc = scaladoc(op, noParens, target, ownerSimple, ownerMembers)
        return "${doc}    def ${op.name}($params): $returnType =\n      self.${op.name}($delegateArgs)"
    }

    /** Direct-style extensions trait for one owner, mixed into its companion object. */
    fun directStyle(owner: String, operations: List<CatalogOperation>): String {
        val simple = requireWrappable(owner)
        val noParens = operations
            .filter { it.kind == "CAPTURED" && it.parameters.isEmpty() }
            .map { it.name }
            .toSet()
        val ownerMembers = operations.map { it.name }.toSet()
        val body = operations
            .filterNot { it.name in HANDWRITTEN_OPS[owner].orEmpty() }
            .flatMap { op ->
                val sig = signature(op, Target.DIRECT)
                val call = "self.asJava.${op.name}(${sig.javaArgs})"
                val converted = if (sig.returnType == "Unit") call else mapType(JavaTypeSpelling.parse(op.returns.type), Target.DIRECT, owner).toScala(call)
                val ann = targetNameAnnotation(op, operations)
                val primary = "${scaladoc(op, noParens, Target.DIRECT, simple, ownerMembers)}$ann    def ${op.name}${parenthesized(op, sig.params)}: ${sig.returnType} =\n      $converted"
                val convenience = varargsConvenienceOverload(op, operations, Target.DIRECT, sig.returnType, noParens, simple, ownerMembers)
                listOfNotNull(primary, convenience)
            }
            .joinToString("\n\n")
        return "/** Generated direct-style operations mixed into `$simple`. */\n" +
            "trait ${simple}Ops {\n  extension (self: $simple) {\n\n$body\n  }\n}"
    }

    /**
     * Cats forwards trait for one owner, mixed into its companion object. `CAPTURED` operations
     * forward purely, with no `F[_]`; `READ` and `MUTATION` run through `Execution[F]`.
     */
    fun catsForwards(owner: String, operations: List<CatalogOperation>): String {
        val simple = requireWrappable(owner)
        // Server[F] owns the execution; every other handle reaches it through its server.
        val executionReceiver = if (owner == SERVER) "self" else "self.server"
        val generated = operations
            // Session.server() and the like would collide with the handwritten `server` field every
            // non-Server Cats handle carries (-Werror: "extension will never be selected").
            .filterNot { owner != SERVER && it.name == "server" && it.parameters.isEmpty() }
            // batch(), chain(), channel(), and the reserving variants are handwritten so replay,
            // admission bounds, and shared-wait capacity stay under Execution.
            .filterNot { it.name in HANDWRITTEN_OPS[owner].orEmpty() }
        val noParens = generated
            .filter { it.parameters.isEmpty() }
            .map { it.name }
            .toSet()
        val ownerMembers = generated.map { it.name }.toSet()
        val body = generated.flatMap { op ->
            val sig = signature(op, Target.CATS)
            // self.underlying.asJava.op(...), not self.underlying.op(...): the latter would resolve
            // through the direct-style facade's same-named extension; the Java member sidesteps
            // extension resolution entirely. A SUBSYSTEM_HANDLES owner holds the raw Java handle
            // directly on the Cats side rather than a direct-style wrapper.
            val javaReceiver = if (owner in SUBSYSTEM_HANDLES) "self.underlying" else "self.underlying.asJava"
            val javaCall = "$javaReceiver.${op.name}(${sig.javaArgs})"
            val converted = if (sig.returnType == "Unit") javaCall else mapType(JavaTypeSpelling.parse(op.returns.type), Target.CATS, owner).toScala(javaCall)
            val (primary, returnType) = if (op.kind == "CAPTURED" && op.throws.isEmpty()) {
                "${scaladoc(op, noParens, Target.CATS, simple, ownerMembers)}${targetNameAnnotation(op, generated)}    def ${op.name}${parenthesized(op, sig.params)}: ${sig.returnType} =\n      $converted" to sig.returnType
            } else if (op.kind == "CAPTURED") {
                val paramClause = if (sig.params.isEmpty()) "" else "(${sig.params})"
                "${scaladoc(op, noParens, Target.CATS, simple, ownerMembers)}${targetNameAnnotation(op, generated)}    def ${op.name}$paramClause: F[${sig.returnType}] =\n      $executionReceiver.execution.delay($converted)" to "F[${sig.returnType}]"
            } else {
                val paramClause = if (sig.params.isEmpty()) "" else "(${sig.params})"
                "${scaladoc(op, noParens, Target.CATS, simple, ownerMembers)}${targetNameAnnotation(op, generated)}    def ${op.name}$paramClause: F[${sig.returnType}] =\n      $executionReceiver.execution($converted)" to "F[${sig.returnType}]"
            }
            val convenience = varargsConvenienceOverload(op, generated, Target.CATS, returnType, noParens, simple, ownerMembers)
            listOfNotNull(primary, convenience)
        }.joinToString("\n\n")
        return "/** Generated Cats Effect operations mixed into `$simple`. */\n" +
            "trait ${simple}Ops {\n  extension [F[_]](self: $simple[F]) {\n\n$body\n  }\n}"
    }

    /**
     * One file for every owner, direct style, inside `io.github.libtmux.scaladsl.generated` so
     * companion objects mix them in without polluting `io.github.libtmux.scaladsl.*`.
     */
    fun combinedDirectStyle(catalog: Catalog): String {
        val imports = "import io.github.libtmux.scaladsl.{Buffers, Client, Commands, Environment, Hooks, Keys, MessageLog, Options, Pane, Prompt, Server, Session, Shell, Window}"
        val blocks = byOwner(catalog, ALL_WRAPPED_HANDLES).map { (owner, ops) -> directStyle(owner, ops) }
        return "package io.github.libtmux.scaladsl.generated\n\n$HEADER\n\n$imports\n\n${blocks.joinToString("\n\n")}\n"
    }

    /** As [combinedDirectStyle], for the Cats forwards inside `io.github.libtmux.scaladsl.catseffect.generated`. */
    fun combinedCatsForwards(catalog: Catalog): String {
        val imports = "import io.github.libtmux.scaladsl.catseffect.{Buffers, CapturedServer, Client, ClientAttachment, Commands, Environment, Hooks, Keys, MessageLog, Options, Pane, Prompt, Server, Session, Shell, Window}"
        val blocks = byOwner(catalog, ALL_WRAPPED_HANDLES).map { (owner, ops) -> catsForwards(owner, ops) }
        return "package io.github.libtmux.scaladsl.catseffect.generated\n\n$HEADER\n\n$imports\n\n${blocks.joinToString("\n\n")}\n"
    }

    /**
     * `owner#name(paramType,...)`, the same shape [io.github.libtmux.codegen.kotlin.OperationGenerator]
     * uses for its own `HANDWRITTEN_OVERRIDES`.
     */
    private fun stableId(operation: CatalogOperation): String =
        "${operation.owner}#${operation.name}(${operation.parameters.joinToString(",") { it.type }})"

    /**
     * `Options#get(String)`/`set(String, String)` sit beside a generic `OptionKey<T>` overload of the
     * same name this generator cannot emit (no bare-type-variable mapping). Two separate `extension`
     * clauses for the same name and receiver compete rather than complement each other in Scala 3's
     * extension search, picking whichever one it finds first regardless of which overload actually
     * matches the call; both overloads are handwritten together in one clause in `Subsystems.scala`
     * instead, so [io.github.libtmux.scaladsl.catseffect.Options] gets one coherent overload set.
     */
    private val HANDWRITTEN_OVERRIDES = setOf(
        "io.github.libtmux.Options#get(java.lang.String)",
        "io.github.libtmux.Options#set(java.lang.String,java.lang.String)",
        "io.github.libtmux.Options#setIfAbsent(java.lang.String,java.lang.String)",
        "io.github.libtmux.Options#unset(java.lang.String)",
        "io.github.libtmux.Pane#respawn()",
        "io.github.libtmux.Pane#respawn(java.lang.String[])",
        "io.github.libtmux.Pane#sendKeys(java.util.List<java.lang.String>)",
        "io.github.libtmux.Pane#sendLiteral(java.util.List<java.lang.String>)",
        "io.github.libtmux.Server#run(java.util.List<java.lang.String>)",
        "io.github.libtmux.Window#moveTo(io.github.libtmux.Session)",
        "io.github.libtmux.Window#moveTo(io.github.libtmux.Session,int)",
    )

    /**
     * Every wrappable owner the catalog names, in catalog order, with its generatable operations.
     * Handwritten overrides (`Options#get`/`set`/`setIfAbsent`/`unset`, `Pane#respawn`/
     * `sendKeys`/`sendLiteral`, `Server#cmd`/`run`, `Window#moveTo`) and generic methods carrying a
     * bare type variable are
     * emitted by hand inside a single `extension` block per companion so Scala 3 overload resolution
     * sees every overload together.
     *
     * @param owners which owners are wrappable for the facade being generated: [ALL_WRAPPED_HANDLES]
     * @throws IllegalArgumentException if an operation carries a kind this generator does not know
     */
    fun byOwner(
        catalog: Catalog,
        owners: Set<String> = ALL_WRAPPED_HANDLES,
    ): List<Pair<String, List<CatalogOperation>>> {
        catalog.operations.forEach {
            require(it.kind in KNOWN_KINDS) { "unknown operation kind '${it.kind}' on ${it.owner}#${it.name}" }
        }
        val generatable = catalog.operations.filter { op ->
            op.kind in GENERATABLE_KINDS &&
                op.owner in owners &&
                op.typeParameters.isEmpty() &&
                stableId(op) !in HANDWRITTEN_OVERRIDES &&
                op.parameters.none { p -> p.type.startsWith("java.util.function.Consumer<") }
        }
        return generatable.map { it.owner }.distinct().map { owner -> owner to generatable.filter { it.owner == owner } }
    }
}
