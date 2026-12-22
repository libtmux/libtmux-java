package io.github.libtmux.codegen.scala

import io.github.libtmux.codegen.catalog.CatalogOperation
import io.github.libtmux.codegen.catalog.CatalogParameter
import io.github.libtmux.codegen.catalog.CatalogType
import io.github.libtmux.codegen.catalog.readOperationCatalog
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ScalaOperationGeneratorTest {

    private val catalog = readOperationCatalog(fixture("operation-catalog-scala.json"))
    private val paneOps = ScalaOperationGenerator.byOwner(catalog).toMap().getValue("io.github.libtmux.Pane")
    private val direct = ScalaOperationGenerator.directStyle("io.github.libtmux.Pane", paneOps)
    private val cats = ScalaOperationGenerator.catsForwards("io.github.libtmux.Pane", paneOps)

    private fun fixture(name: String): File =
        File(requireNotNull(javaClass.classLoader.getResource(name)) { "missing fixture $name" }.toURI())

    @Test
    fun `a mutation forwards to the Java member`() {
        assertTrue(direct.contains("def sendLine(command: String): Unit =\n      self.asJava.sendLine(command)"), direct)
    }

    @Test
    fun `a trailing varargs parameter stays varargs and is spread`() {
        val op = CatalogOperation(
            owner = "io.github.libtmux.Pane",
            name = "respawn",
            kind = "MUTATION",
            parameters = listOf(CatalogParameter("command", "java.lang.String[]", false)),
            returns = CatalogType("void", false),
            summary = "Restarts with command.",
            varargs = true,
        )
        val generated = ScalaOperationGenerator.directStyle("io.github.libtmux.Pane", listOf(op))
        assertTrue(generated.contains("def respawn(command: String*): Unit =\n      self.asJava.respawn(command*)"), generated)
    }

    @Test
    fun `non-String varargs and array parameters map element types cleanly`() {
        val op = CatalogOperation(
            owner = "io.github.libtmux.Pane",
            name = "selectIds",
            kind = "MUTATION",
            parameters = listOf(
                CatalogParameter("existing", "io.github.libtmux.PaneId[]", false),
                CatalogParameter("more", "io.github.libtmux.PaneId[]", false),
            ),
            returns = CatalogType("io.github.libtmux.PaneId[]", false),
            summary = "Selects pane IDs.",
            varargs = true,
        )
        val generated = ScalaOperationGenerator.directStyle("io.github.libtmux.Pane", listOf(op))
        assertTrue(generated.contains("existing: Seq[io.github.libtmux.scaladsl.PaneId]"), generated)
        assertTrue(generated.contains("more: io.github.libtmux.scaladsl.PaneId*"), generated)
        assertTrue(generated.contains("Vector[io.github.libtmux.scaladsl.PaneId]"), generated)
        assertTrue(generated.contains("more.map(e => e.asJava)*"), generated)
        assertTrue(generated.contains("existing.map(e => e.asJava).toArray(using _root_.scala.reflect.ClassTag(classOf[io.github.libtmux.PaneId]))"), generated)
    }

    @Test
    fun `generated scaladoc propagates catalog throws tags`() {
        val op = CatalogOperation(
            owner = "io.github.libtmux.Pane",
            name = "currentPath",
            kind = "CAPTURED",
            parameters = emptyList(),
            returns = CatalogType("java.nio.file.Path", false),
            summary = "Reads the path.",
            throws = mapOf("java.nio.file.InvalidPathException" to "if the path   is\n  not valid for {@code Path.of}"),
        )
        val generated = ScalaOperationGenerator.directStyle("io.github.libtmux.Pane", listOf(op))
        assertTrue(generated.contains("@throws java.nio.file.InvalidPathException"), generated)
        assertTrue(generated.contains("if the path is not valid for `Path.of`"), generated)
        val mutOp = op.copy(name = "kill", kind = "MUTATION")
        val catsMut = ScalaOperationGenerator.catsForwards("io.github.libtmux.Pane", listOf(mutOp))
        assertTrue(catsMut.contains("raised in `F` — if the path is not valid for `Path.of`"), catsMut)
        assertTrue(
            catsMut.contains("@throws io.github.libtmux.exception.ServerClosedException\n      *   raised in `F` — if the server scope is closed"),
            "missing ServerClosedException @throws on Cats MUTATION:\n$catsMut",
        )
        assertFalse(generated.contains("ServerClosedException"), "unexpected ServerClosedException on direct op:\n$generated")
        val readOp = op.copy(name = "readTitle", kind = "READ", throws = emptyMap())
        val catsRead = ScalaOperationGenerator.catsForwards("io.github.libtmux.Pane", listOf(readOp))
        assertTrue(
            catsRead.contains("@throws io.github.libtmux.exception.ServerClosedException\n      *   raised in `F` — if the server scope is closed"),
            "missing ServerClosedException @throws on Cats READ:\n$catsRead",
        )
        val catsCap = ScalaOperationGenerator.catsForwards("io.github.libtmux.Pane", listOf(op))
        assertTrue(catsCap.contains("def currentPath: F[java.nio.file.Path] ="), catsCap)
        assertTrue(catsCap.contains("self.server.execution.delay("), catsCap)
        assertTrue(catsCap.contains("raised in `F` — if the path is not valid for `Path.of`"), catsCap)
        assertFalse(catsCap.contains("ServerClosedException"), "unexpected ServerClosedException on Cats CAPTURED:\n$catsCap")
        val pureCap = op.copy(name = "currentPathText", throws = emptyMap())
        val catsPureCap = ScalaOperationGenerator.catsForwards("io.github.libtmux.Pane", listOf(pureCap))
        assertTrue(catsPureCap.contains("def currentPathText: java.nio.file.Path ="), catsPureCap)
        assertFalse(catsPureCap.contains("execution.delay"), catsPureCap)
        assertFalse(catsPureCap.contains("ServerClosedException"), "unexpected ServerClosedException on pure CAPTURED:\n$catsPureCap")
    }

    @Test
    fun `a captured operation forwards purely on both facades`() {
        val info = "def info: io.github.libtmux.scaladsl.PaneState ="
        assertTrue(direct.contains(info), direct)
        assertTrue(cats.contains(info), cats)
    }

    @Test
    fun `a mutation is F-wrapped on the Cats facade only`() {
        assertTrue(direct.contains("def kill(): Unit ="), direct)
        assertTrue(cats.contains("def kill: F[Unit] =\n      self.server.execution(self.underlying.asJava.kill())"), cats)
    }

    @Test
    fun `Cats skips the forwards it writes by hand`() {
        val server = ScalaOperationGenerator.combinedCatsForwards(catalog)
        assertFalse(Regex("""def (batch|chain|channel)\(""").containsMatchIn(server), server)
    }

    @Test
    fun `an unknown operation kind fails instead of being skipped`() {
        val corrupted = catalog.copy(operations = catalog.operations.mapIndexed { i, op -> if (i == 0) op.copy(kind = "BOGUS") else op })
        val failure = assertThrows<IllegalArgumentException> { ScalaOperationGenerator.byOwner(corrupted) }
        assertTrue(failure.message!!.contains("BOGUS"))
    }

    @Test
    fun `a subsystem CAPTURED accessor wraps on both direct and Cats facades`() {
        val serverCats = ScalaOperationGenerator.catsForwards(
            "io.github.libtmux.Server",
            ScalaOperationGenerator.byOwner(catalog).toMap().getValue("io.github.libtmux.Server"),
        )
        assertTrue(
            serverCats.contains("def hooks: Hooks[F] =\n      new Hooks(self.underlying.asJava.hooks(), self)"),
            serverCats,
        )
        val paneCats = ScalaOperationGenerator.catsForwards(
            "io.github.libtmux.Pane",
            ScalaOperationGenerator.byOwner(catalog).toMap().getValue("io.github.libtmux.Pane"),
        )
        assertTrue(
            paneCats.contains(
                "def options: Options[F] =\n      new Options(self.underlying.asJava.options(), self.server)",
            ),
            paneCats,
        )
        val serverDirect = ScalaOperationGenerator.combinedDirectStyle(catalog)
        assertTrue(
            serverDirect.contains("def hooks: Hooks =\n      Hooks.wrap(self.asJava.hooks())"),
            "expected direct style to wrap Hooks:\n$serverDirect",
        )
    }

    @Test
    fun `a subsystem owner runs its own READ operation through Execution, not the direct-style facade`() {
        val hooksOps = ScalaOperationGenerator.byOwner(catalog).toMap().getValue("io.github.libtmux.Hooks")
        val cats = ScalaOperationGenerator.catsForwards("io.github.libtmux.Hooks", hooksOps)
        assertTrue(
            cats.contains("def all: F[") && cats.contains("self.server.execution(") && cats.contains("self.underlying.all()"),
            cats,
        )
    }

    @Test
    fun `a Set of a primitive maps to a Scala Set, unconverted`() {
        val environmentOps = ScalaOperationGenerator.byOwner(catalog).toMap().getValue("io.github.libtmux.Environment")
        val cats = ScalaOperationGenerator.catsForwards("io.github.libtmux.Environment", environmentOps)
        assertTrue(cats.contains("def removed: F[Set[String]]"), cats)
    }

    @Test
    fun `a generic method is skipped on both facades, not generated with a broken type`() {
        assertTrue(
            ScalaOperationGenerator.byOwner(catalog).none { it.first == "io.github.libtmux.Options" },
            "Options#set(OptionKey<T>, T) has a type parameter and must not be generated",
        )
    }

    @Test
    fun `direct style wraps subsystem owners and skips handwritten batch, chain, and channel`() {
        val server = ScalaOperationGenerator.combinedDirectStyle(catalog)
        assertFalse(Regex("""def (batch|chain|channel)\(""").containsMatchIn(server), server)
        val directOwners = ScalaOperationGenerator.byOwner(catalog).map { it.first }.toSet()
        assertTrue("io.github.libtmux.Hooks" in directOwners)
        assertTrue("io.github.libtmux.Environment" in directOwners)
    }

    @Test
    fun `List parameters take Seq and List returns stay Vector`() {
        val listParam = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("java.util.List<java.lang.String>"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
            forParameter = true,
        )
        assertEquals("Seq[String]", listParam.scalaType)
        val listReturn = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("java.util.List<java.lang.String>"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
            forParameter = false,
        )
        assertEquals("Vector[String]", listReturn.scalaType)
    }

    @Test
    fun `a type spelling parses its arguments at every depth`() {
        assertEquals(
            JavaTypeSpelling.Named(
                "java.util.Map",
                listOf(
                    JavaTypeSpelling.Named("java.lang.String"),
                    JavaTypeSpelling.Named("java.util.List", listOf(JavaTypeSpelling.ArrayOf(JavaTypeSpelling.Primitive("int")))),
                ),
            ),
            JavaTypeSpelling.parse("java.util.Map<java.lang.String, java.util.List<int[]>>"),
        )
    }

    @Test
    fun `generated Scala contains no raw Javadoc inline tags and formats multi-line comments`() {
        val directAll = ScalaOperationGenerator.combinedDirectStyle(catalog)
        val catsAll = ScalaOperationGenerator.combinedCatsForwards(catalog)
        assertFalse(directAll.contains("{@"), "raw Javadoc tag in direct:\n$directAll")
        assertFalse(catsAll.contains("{@"), "raw Javadoc tag in cats:\n$catsAll")
        assertFalse(directAll.contains("SplitSpec.Builder."), "Java SplitSpec.Builder leaked in direct")
        assertFalse(catsAll.contains("SplitSpec.Builder."), "Java SplitSpec.Builder leaked in cats")
        val translated = ScalaOperationGenerator.translateJavadoc(
            "Uses {@code foo} and {@link #set(String, String) set method} and {@link #stopPiping} and {@link #open} and {@link Server#open} and {@link ServerConfig#maxConcurrentCommands()} and {@link SplitSpec.Builder#keepOnExit} and {@link SplitSpec.Builder#running}.",
            target = ScalaOperationGenerator.Target.DIRECT,
            ownerSimple = "Pane",
            ownerMembers = setOf("set", "stopPiping"),
        )
        assertEquals(
            "Uses `foo` and [[io.github.libtmux.scaladsl.Pane.set set method]] and [[io.github.libtmux.scaladsl.Pane.stopPiping stopPiping]] and `open` and `Server.open` and [[io.github.libtmux.scaladsl.ServerConfig.maxConcurrentCommands ServerConfig.maxConcurrentCommands]] and `SplitSpec.keepOnExit` and `SplitSpec.start`.",
            translated,
        )
        val dur = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("java.time.Duration"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
        )
        assertTrue(dur.toScala("d").startsWith("_root_.scala.jdk.DurationConverters."), dur.toScala("d"))
        assertTrue(dur.toJava("d").startsWith("_root_.scala.jdk.DurationConverters."), dur.toJava("d"))
    }

    @Test
    fun `builder consumer overloads, toBuilder, and reserving ops are omitted`() {
        val directAll = ScalaOperationGenerator.combinedDirectStyle(catalog)
        val catsAll = ScalaOperationGenerator.combinedCatsForwards(catalog)
        assertFalse(directAll.contains("def batchReservingCapacity"), "batchReservingCapacity leaked in direct")
        assertFalse(directAll.contains("def chainReservingCapacity"), "chainReservingCapacity leaked in direct")
        assertFalse(catsAll.contains("def batchReservingCapacity"), "batchReservingCapacity leaked in cats")
        assertFalse(catsAll.contains("def chainReservingCapacity"), "chainReservingCapacity leaked in cats")
        assertFalse(directAll.contains("def toBuilder"), "toBuilder leaked in direct")
        assertFalse(catsAll.contains("def toBuilder"), "toBuilder leaked in cats")
        assertFalse(directAll.contains(".Builder =>"), "Builder consumer leaked in direct")
        assertFalse(catsAll.contains(".Builder =>"), "Builder consumer leaked in cats")
        val spec = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("io.github.libtmux.SessionSpec"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
        )
        assertEquals("io.github.libtmux.scaladsl.SessionSpec", spec.scalaType)
        assertEquals("s.asJava", spec.toJava("s"))
        val cfg = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("io.github.libtmux.ServerConfig"),
            ScalaOperationGenerator.Target.CATS,
            "io.github.libtmux.Server",
        )
        assertEquals("io.github.libtmux.scaladsl.ServerConfig", cfg.scalaType)
        assertEquals("io.github.libtmux.scaladsl.ServerConfig.wrap(c)", cfg.toScala("c"))
        val filter = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("io.github.libtmux.query.FilterExpr<io.github.libtmux.Pane>"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
        )
        assertEquals("io.github.libtmux.scaladsl.query.Expr[io.github.libtmux.scaladsl.Pane]", filter.scalaType)
    }

    @Test
    fun `unmapped Java types outside the allowlist fail codegen`() {
        val error = org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
            ScalaOperationGenerator.mapType(
                JavaTypeSpelling.parse("com.example.UnmappedType"),
                ScalaOperationGenerator.Target.DIRECT,
                "io.github.libtmux.Server",
            )
        }
        assertTrue(error.message!!.contains("UnmappedType"))
    }

    @Test
    fun `handwritten op filter is scoped by owner and scaladoc drops parens only on pure zero-arg refs`() {
        val windowOps = listOf(
            CatalogOperation(
                owner = "io.github.libtmux.Window",
                name = "channel",
                kind = "CAPTURED",
                parameters = emptyList(),
                returns = CatalogType("java.lang.String", false),
                summary = "Reads {@link #layout()} after {@link #kill()}.",
            ),
            CatalogOperation(
                owner = "io.github.libtmux.Window",
                name = "layout",
                kind = "CAPTURED",
                parameters = emptyList(),
                returns = CatalogType("java.lang.String", false),
                summary = "Current layout.",
            ),
            CatalogOperation(
                owner = "io.github.libtmux.Window",
                name = "kill",
                kind = "MUTATION",
                parameters = emptyList(),
                returns = CatalogType("void", false),
                summary = "Kills this window.",
            ),
        )
        val direct = ScalaOperationGenerator.directStyle("io.github.libtmux.Window", windowOps)
        assertTrue(direct.contains("def channel: String"), "Window.channel should not be dropped:\n$direct")
        assertTrue(
            direct.contains("Reads [[io.github.libtmux.scaladsl.Window.layout layout]] after [[io.github.libtmux.scaladsl.Window.kill kill()]]."),
            "direct scaladoc mismatch:\n$direct",
        )
        val cats = ScalaOperationGenerator.catsForwards("io.github.libtmux.Window", windowOps)
        assertTrue(cats.contains("def channel: String"), "Cats Window.channel should not be dropped:\n$cats")
        assertTrue(
            cats.contains("Reads [[io.github.libtmux.scaladsl.catseffect.Window.layout layout]] after [[io.github.libtmux.scaladsl.catseffect.Window.kill kill]]."),
            "cats scaladoc mismatch:\n$cats",
        )
    }

    @Test
    fun `cats wraps CapturedServer and ClientAttachment in effect-scoped mirrors`() {
        val captured = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("io.github.libtmux.CapturedServer"),
            ScalaOperationGenerator.Target.CATS,
            "io.github.libtmux.Server",
        )
        assertEquals("CapturedServer[F]", captured.scalaType)
        assertEquals("new CapturedServer(j, self)", captured.toScala("j"))

        val attachment = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("io.github.libtmux.ClientAttachment"),
            ScalaOperationGenerator.Target.CATS,
            "io.github.libtmux.Client",
        )
        assertEquals("ClientAttachment[F]", attachment.scalaType)
        assertEquals("new ClientAttachment(j, self.server)", attachment.toScala("j"))
    }

    @Test
    fun `durations inside containers are converted instead of passed through`() {
        val opt = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("java.util.Optional<java.time.Duration>"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
        )
        assertEquals("Option[scala.concurrent.duration.FiniteDuration]", opt.scalaType)
        assertTrue(opt.toScala("x").contains("JavaDurationOps"), opt.toScala("x"))

        val list = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("java.util.List<java.time.Duration>"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
        )
        assertEquals("Vector[scala.concurrent.duration.FiniteDuration]", list.scalaType)
        assertTrue(list.toScala("xs").contains("JavaDurationOps"), list.toScala("xs"))
    }

    @Test
    fun `maps convert between VectorMap and Java Map`() {
        val map = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("java.util.Map<java.lang.String, java.lang.String>"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
        )
        assertEquals(
            "_root_.scala.collection.immutable.VectorMap[String, String]",
            map.scalaType,
        )
        assertTrue(map.toScala("m").contains("VectorMap.from"), map.toScala("m"))
        assertTrue(map.toJava("m").contains("MapHasAsJava"), map.toJava("m"))

        val nested = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse(
                "java.util.Map<io.github.libtmux.PaneId, java.util.Map<java.lang.String, java.lang.String>>"
            ),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
        )
        assertTrue(
            nested.toScala("m").contains(".asScala.iterator.map("),
            "mapped Java maps must stream through iterator to preserve insertion order: ${nested.toScala("m")}",
        )
        assertFalse(
            nested.toScala("m").contains(".asScala.map("),
            "mutable.Map.map drops LinkedHashMap insertion order: ${nested.toScala("m")}",
        )

        val mapParam = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("java.util.Map<java.lang.String, java.lang.String>"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
            forParameter = true,
        )
        assertEquals("Map[String, String]", mapParam.scalaType)
    }

    @Test
    fun `OptionalInt and OptionalLong map to Scala Option`() {
        val optInt = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("java.util.OptionalInt"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
        )
        assertEquals("Option[Int]", optInt.scalaType)
        assertTrue(optInt.toScala("i").contains("RichOptionalInt"), optInt.toScala("i"))

        val optLong = ScalaOperationGenerator.mapType(
            JavaTypeSpelling.parse("java.util.OptionalLong"),
            ScalaOperationGenerator.Target.DIRECT,
            "io.github.libtmux.Server",
        )
        assertEquals("Option[Long]", optLong.scalaType)
        assertTrue(optLong.toScala("l").contains("RichOptionalLong"), optLong.toScala("l"))
    }

    @Test
    fun `List overload colliding with String varargs gets targetName disambiguation`() {
        val ops = listOf(
            CatalogOperation(
                owner = "io.github.libtmux.Pane",
                name = "sendKeys",
                kind = "MUTATION",
                parameters = listOf(CatalogParameter("keys", "java.lang.String", false)),
                returns = CatalogType("void", false),
                summary = "Sends varargs keys.",
                varargs = true,
            ),
            CatalogOperation(
                owner = "io.github.libtmux.Pane",
                name = "sendKeys",
                kind = "MUTATION",
                parameters = listOf(CatalogParameter("keys", "java.util.List<java.lang.String>", false)),
                returns = CatalogType("void", false),
                summary = "Sends list keys.",
            ),
        )
        val generated = ScalaOperationGenerator.directStyle("io.github.libtmux.Pane", ops)
        assertTrue(
            generated.contains("@_root_.scala.annotation.targetName(\"sendKeysSeq\")"),
            "missing targetName disambiguation:\n$generated",
        )
    }

    @Test
    fun `non-String List overload colliding with varargs gets targetName disambiguation`() {
        val ops = listOf(
            CatalogOperation(
                owner = "io.github.libtmux.Pane",
                name = "selectAll",
                kind = "MUTATION",
                parameters = listOf(CatalogParameter("ids", "io.github.libtmux.PaneId", false)),
                returns = CatalogType("void", false),
                summary = "Selects varargs panes.",
                varargs = true,
            ),
            CatalogOperation(
                owner = "io.github.libtmux.Pane",
                name = "selectAll",
                kind = "MUTATION",
                parameters = listOf(CatalogParameter("ids", "java.util.List<io.github.libtmux.PaneId>", false)),
                returns = CatalogType("void", false),
                summary = "Selects list of panes.",
            ),
        )
        val generated = ScalaOperationGenerator.directStyle("io.github.libtmux.Pane", ops)
        assertTrue(
            generated.contains("@_root_.scala.annotation.targetName(\"selectAllSeq\")"),
            "missing non-String targetName disambiguation:\n$generated",
        )
    }

    @Test
    fun `boxed Integer lists unbox to Int and Map parameters stay immutable`() {
        val ops = listOf(
            CatalogOperation(
                owner = "io.github.libtmux.Pane",
                name = "ids",
                kind = "CAPTURED",
                parameters = emptyList(),
                returns = CatalogType("java.util.List<java.lang.Integer>", false),
                summary = "Returns boxed ints.",
            ),
            CatalogOperation(
                owner = "io.github.libtmux.Pane",
                name = "applyEnv",
                kind = "MUTATION",
                parameters = listOf(CatalogParameter("env", "java.util.Map<java.lang.String, java.lang.String>", false)),
                returns = CatalogType("void", false),
                summary = "Applies env map.",
            ),
        )
        val generated = ScalaOperationGenerator.directStyle("io.github.libtmux.Pane", ops)
        assertTrue(generated.contains("Vector[Int]"), "expected Vector[Int]:\n$generated")
        assertTrue(generated.contains(".intValue()"), "expected .intValue():\n$generated")
        assertTrue(generated.contains("env: Map[String, String]"), "expected immutable Map:\n$generated")
        assertTrue(!generated.contains("scala.collection.Map"), "unexpected mutable-allowing Map:\n$generated")
    }

    @Test
    fun `trailing List String operations generate varargs convenience overloads without targetName`() {
        val varsOps = listOf(
            CatalogOperation(
                owner = "io.github.libtmux.Server",
                name = "variables",
                kind = "READ",
                parameters = listOf(CatalogParameter("names", "java.util.List<java.lang.String>", false)),
                returns = CatalogType("java.util.Map<java.lang.String, java.lang.String>", false),
                summary = "Reads variables.",
            ),
        )
        val directVars = ScalaOperationGenerator.directStyle("io.github.libtmux.Server", varsOps)
        val catsVars = ScalaOperationGenerator.catsForwards("io.github.libtmux.Server", varsOps)
        assertTrue(
            directVars.contains("def variables(first: String, rest: String*): _root_.scala.collection.immutable.VectorMap[String, String] =\n      self.variables(first +: rest)"),
            "missing direct Server.variables varargs overload:\n$directVars",
        )
        assertTrue(
            catsVars.contains("def variables(first: String, rest: String*): F[_root_.scala.collection.immutable.VectorMap[String, String]] =\n      self.variables(first +: rest)"),
            "missing Cats Server.variables varargs overload:\n$catsVars",
        )
        assertFalse(directVars.contains("targetName"), "unexpected targetName on variables:\n$directVars")
        assertFalse(catsVars.contains("targetName"), "unexpected targetName on variables:\n$catsVars")

        val hookOps = listOf(
            CatalogOperation(
                owner = "io.github.libtmux.Hooks",
                name = "set",
                kind = "MUTATION",
                parameters = listOf(
                    CatalogParameter("event", "java.lang.String", false),
                    CatalogParameter("command", "java.lang.String", false),
                ),
                returns = CatalogType("void", false),
                summary = "Sets raw hook.",
            ),
            CatalogOperation(
                owner = "io.github.libtmux.Hooks",
                name = "set",
                kind = "MUTATION",
                parameters = listOf(
                    CatalogParameter("event", "java.lang.String", false),
                    CatalogParameter("command", "java.util.List<java.lang.String>", false),
                ),
                returns = CatalogType("void", false),
                summary = "Sets hook words.",
            ),
        )
        val directHooks = ScalaOperationGenerator.directStyle("io.github.libtmux.Hooks", hookOps)
        val catsHooks = ScalaOperationGenerator.catsForwards("io.github.libtmux.Hooks", hookOps)
        assertTrue(
            directHooks.contains("def set(event: String, first: String, second: String, rest: String*): Unit =\n      self.set(event, first +: second +: rest)"),
            "missing direct Hooks.set 2+-word varargs overload:\n$directHooks",
        )
        assertTrue(
            catsHooks.contains("def set(event: String, first: String, second: String, rest: String*): F[Unit] =\n      self.set(event, first +: second +: rest)"),
            "missing Cats Hooks.set 2+-word varargs overload:\n$catsHooks",
        )
    }

    @Test
    fun `nested List parameter forwards forParameter recursively`() {
        val nestedOps = listOf(
            CatalogOperation(
                owner = "io.github.libtmux.Server",
                name = "runGroups",
                kind = "MUTATION",
                parameters = listOf(
                    CatalogParameter("groups", "java.util.List<java.util.List<java.lang.String>>", false),
                ),
                returns = CatalogType("void", false),
                summary = "Runs command groups.",
            ),
        )
        val generated = ScalaOperationGenerator.directStyle("io.github.libtmux.Server", nestedOps)
        assertTrue(
            generated.contains("groups: Seq[Seq[String]]"),
            "expected recursive Seq[Seq[String]]:\n$generated",
        )
        assertFalse(
            generated.contains("Seq[Vector[String]]"),
            "unexpected return-shaped Vector inside parameter:\n$generated",
        )
    }

    @Test
    fun `primitive and reference array parameters emit explicit ClassTag`() {
        val retOp = listOf(
            CatalogOperation(
                owner = "io.github.libtmux.Server",
                name = "tags",
                kind = "READ",
                parameters = emptyList(),
                returns = CatalogType("java.lang.String[]", false),
                summary = "Lists tags.",
            ),
        )
        val retGen = ScalaOperationGenerator.directStyle("io.github.libtmux.Server", retOp)
        assertTrue(retGen.contains("def tags(): Vector[String]"), "expected Vector[String]:\n$retGen")

        val paramOp = listOf(
            CatalogOperation(
                owner = "io.github.libtmux.Server",
                name = "setIds",
                kind = "MUTATION",
                parameters = listOf(CatalogParameter("ids", "int[]", false)),
                returns = CatalogType("void", false),
                summary = "Sets ids.",
            ),
        )
        val paramGen = ScalaOperationGenerator.directStyle("io.github.libtmux.Server", paramOp)
        assertTrue(
            paramGen.contains("ids.toArray(using _root_.scala.reflect.ClassTag.Int)"),
            "expected explicit ClassTag.Int:\n$paramGen",
        )
    }
}
