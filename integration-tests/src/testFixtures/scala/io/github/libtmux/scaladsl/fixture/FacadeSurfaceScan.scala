package io.github.libtmux.scaladsl.fixture

import scala.quoted.*

/** Compile-time signature scan ensuring the Scala facades do not leak Java
  * collections, `Optional`s, `java.time.Duration`, or raw `ServerMirror.View`
  * in their public API surface (outside explicit `.asJava` / `wrap` escape
  * hatches).
  *
  * Classifies test classes by symbol full-name segments rather than
  * `pos.sourceFile`, so it stays clean under `-Xcheck-macros` on classpath
  * symbols that carry no source position.
  */
object FacadeSurfaceScan {
  inline def leaks: List[String] = ${ leaksImpl }
  inline def memberNames(inline objectName: String): List[String] = ${
    memberNamesImpl('objectName)
  }
  inline def classMemberNames(inline className: String): List[String] = ${
    classMemberNamesImpl('className)
  }
  inline def packagePublicNames(inline pkgName: String): List[String] = ${
    packagePublicNamesImpl('pkgName)
  }

  // Intentional Java allowlist (not listed below):
  // - `io.github.libtmux.OptionKey`: interop overload on `Options`
  // - `io.github.libtmux.control.EventSubscription`: low-level escape hatch in
  //   `Flows.subscription` and `Observation.apply`
  // - JDK standard value types: `ByteBuffer`, `Pattern`, `Path`, `Instant`
  private val ForbiddenTypes = Set(
    "java.util.Optional",
    "java.util.OptionalInt",
    "java.util.OptionalLong",
    "java.util.List",
    "java.util.Map",
    "java.util.Set",
    "java.time.Duration",
    "io.github.libtmux.snapshot.ServerMirror.Capture",
    "io.github.libtmux.snapshot.ServerMirror.View",
    "io.github.libtmux.Server.Builder",
    "io.github.libtmux.ServerConfig.Builder",
    "io.github.libtmux.ServerLaunch.Builder",
    "io.github.libtmux.SessionSpec.Builder",
    "io.github.libtmux.WindowSpec.Builder",
    "io.github.libtmux.SplitSpec.Builder",
    "io.github.libtmux.CaptureSpec.Builder",
    "io.github.libtmux.ServerEndpoint",
    "io.github.libtmux.PaneSize",
    "io.github.libtmux.PaneStart",
    "io.github.libtmux.WindowLayout",
    "io.github.libtmux.control.Notification",
    "io.github.libtmux.transport.OperationObserver",
    "io.github.libtmux.transport.OperationReport"
  )

  private val ForbiddenJavaReturnTypes = Set(
    "io.github.libtmux.PaneId",
    "io.github.libtmux.SessionId",
    "io.github.libtmux.WindowId",
    "io.github.libtmux.WindowIndex",
    "io.github.libtmux.Dimensions",
    "io.github.libtmux.PanePosition",
    "io.github.libtmux.PaneEdges",
    "io.github.libtmux.BufferInfo",
    "io.github.libtmux.TmuxVersion",
    "io.github.libtmux.Direction",
    "io.github.libtmux.Layout",
    "io.github.libtmux.PaneMode",
    "io.github.libtmux.SplitDirection",
    "io.github.libtmux.TextOutcome",
    "io.github.libtmux.WakeReason",
    "io.github.libtmux.WindowPlacement",
    "io.github.libtmux.ServerIdentity",
    "io.github.libtmux.PaneRun",
    "io.github.libtmux.TextWait",
    "io.github.libtmux.SessionSpec",
    "io.github.libtmux.WindowSpec",
    "io.github.libtmux.SplitSpec",
    "io.github.libtmux.CaptureSpec",
    "io.github.libtmux.ServerConfig",
    "io.github.libtmux.ServerLaunch",
    "io.github.libtmux.CapturedServer",
    "io.github.libtmux.ClientAttachment",
    "io.github.libtmux.batch.BatchResult",
    "io.github.libtmux.batch.OperationOutcome",
    "io.github.libtmux.batch.OperationResult",
    "io.github.libtmux.control.ControlEvent",
    "io.github.libtmux.control.ControlReply",
    "io.github.libtmux.control.EventSubscription.Delivery",
    "io.github.libtmux.control.EventSubscription.EndReason",
    "io.github.libtmux.control.EventSubscription.Termination",
    "io.github.libtmux.control.PaneOutput",
    "io.github.libtmux.control.PaneOutputDecoder",
    "io.github.libtmux.snapshot.ClientState",
    "io.github.libtmux.snapshot.PaneState",
    "io.github.libtmux.snapshot.ServerSnapshot",
    "io.github.libtmux.snapshot.SessionState",
    "io.github.libtmux.snapshot.WindowContext",
    "io.github.libtmux.snapshot.WindowState",
    "io.github.libtmux.transport.CommandResult",
    "io.github.libtmux.transport.DispatchOutcome",
    "io.github.libtmux.transport.Idempotence"
  )

  private val ForbiddenCatsReturnTypes = Set(
    "io.github.libtmux.scaladsl.Server",
    "io.github.libtmux.scaladsl.Session",
    "io.github.libtmux.scaladsl.Window",
    "io.github.libtmux.scaladsl.Pane",
    "io.github.libtmux.scaladsl.Client",
    "io.github.libtmux.scaladsl.CapturedServer",
    "io.github.libtmux.scaladsl.ClientAttachment",
    "io.github.libtmux.scaladsl.ControlClient",
    "io.github.libtmux.scaladsl.Channel",
    "io.github.libtmux.scaladsl.Hooks",
    "io.github.libtmux.scaladsl.Options",
    "io.github.libtmux.scaladsl.Shell",
    "io.github.libtmux.scaladsl.Commands",
    "io.github.libtmux.scaladsl.Buffers",
    "io.github.libtmux.scaladsl.Environment",
    "io.github.libtmux.scaladsl.MessageLog",
    "io.github.libtmux.scaladsl.Prompt",
    "io.github.libtmux.scaladsl.Keys",
    "io.github.libtmux.scaladsl.live.LiveView",
    "io.github.libtmux.scaladsl.streaming.Observation"
  )

  private val ExcludedMembers = Set(
    "asJava",
    "asJavaRaw",
    "unsafeJava",
    "fromJava",
    "wrap",
    "equals",
    "hashCode",
    "toString",
    "getClass",
    "notify",
    "notifyAll",
    "wait",
    "clone",
    "finalize",
    "synchronized",
    "ne",
    "eq",
    "##",
    "==",
    "!=",
    "isInstanceOf",
    "asInstanceOf"
  )

  private val AllowedCatsDirectSessionParams = Set(
    ("io.github.libtmux.scaladsl.catseffect.ControlClient", "attach"),
    ("io.github.libtmux.scaladsl.catseffect.LiveView", "attach")
  )

  private val TargetObjects = List(
    "io.github.libtmux.scaladsl.Server",
    "io.github.libtmux.scaladsl.Session",
    "io.github.libtmux.scaladsl.Window",
    "io.github.libtmux.scaladsl.Pane",
    "io.github.libtmux.scaladsl.Client",
    "io.github.libtmux.scaladsl.Hooks",
    "io.github.libtmux.scaladsl.Options",
    "io.github.libtmux.scaladsl.Shell",
    "io.github.libtmux.scaladsl.Commands",
    "io.github.libtmux.scaladsl.Buffers",
    "io.github.libtmux.scaladsl.Environment",
    "io.github.libtmux.scaladsl.MessageLog",
    "io.github.libtmux.scaladsl.Prompt",
    "io.github.libtmux.scaladsl.Keys",
    "io.github.libtmux.scaladsl.Channel",
    "io.github.libtmux.scaladsl.ControlClient",
    "io.github.libtmux.scaladsl.live.LiveView",
    "io.github.libtmux.scaladsl.streaming.Observation",
    "io.github.libtmux.scaladsl.PaneState",
    "io.github.libtmux.scaladsl.WindowState",
    "io.github.libtmux.scaladsl.SessionState",
    "io.github.libtmux.scaladsl.ClientState",
    "io.github.libtmux.scaladsl.ServerSnapshot",
    "io.github.libtmux.scaladsl.ServerIdentity",
    "io.github.libtmux.scaladsl.CommandResult",
    "io.github.libtmux.scaladsl.BatchResult",
    "io.github.libtmux.scaladsl.OperationResult",
    "io.github.libtmux.scaladsl.PaneRun",
    "io.github.libtmux.scaladsl.TextWait",
    "io.github.libtmux.scaladsl.ClientAttachment",
    "io.github.libtmux.scaladsl.CapturedServer",
    "io.github.libtmux.scaladsl.ControlReply",
    "io.github.libtmux.scaladsl.PaneOutput",
    "io.github.libtmux.scaladsl.PaneOutputDecoder",
    "io.github.libtmux.scaladsl.ControlEvent",
    "io.github.libtmux.scaladsl.Termination",
    "io.github.libtmux.scaladsl.Delivery",
    "io.github.libtmux.scaladsl.OptionKey",
    "io.github.libtmux.scaladsl.SessionSpec",
    "io.github.libtmux.scaladsl.WindowSpec",
    "io.github.libtmux.scaladsl.SplitSpec",
    "io.github.libtmux.scaladsl.CaptureSpec",
    "io.github.libtmux.scaladsl.ServerConfig",
    "io.github.libtmux.scaladsl.ServerLaunch",
    "io.github.libtmux.scaladsl.ServerEndpoint",
    "io.github.libtmux.scaladsl.PaneStart",
    "io.github.libtmux.scaladsl.ExitBehavior",
    "io.github.libtmux.scaladsl.OperationReport",
    "io.github.libtmux.scaladsl.query.Expr",
    "io.github.libtmux.scaladsl.query.Fields",
    "io.github.libtmux.scaladsl.query.CardinalityError",
    "io.github.libtmux.scaladsl.oxdirect.Flows",
    "io.github.libtmux.scaladsl.oxdirect.Scoped$package",
    "io.github.libtmux.scaladsl.PaneId",
    "io.github.libtmux.scaladsl.SessionId",
    "io.github.libtmux.scaladsl.WindowId",
    "io.github.libtmux.scaladsl.WindowIndex",
    "io.github.libtmux.scaladsl.WindowContext",
    "io.github.libtmux.scaladsl.Dimensions",
    "io.github.libtmux.scaladsl.PanePosition",
    "io.github.libtmux.scaladsl.PaneEdges",
    "io.github.libtmux.scaladsl.BufferInfo",
    "io.github.libtmux.scaladsl.TmuxVersion",
    "io.github.libtmux.scaladsl.WindowLayout",
    "io.github.libtmux.scaladsl.Direction",
    "io.github.libtmux.scaladsl.Layout",
    "io.github.libtmux.scaladsl.PaneMode",
    "io.github.libtmux.scaladsl.SplitDirection",
    "io.github.libtmux.scaladsl.TextOutcome",
    "io.github.libtmux.scaladsl.WakeReason",
    "io.github.libtmux.scaladsl.WindowPlacement",
    "io.github.libtmux.scaladsl.OperationOutcome",
    "io.github.libtmux.scaladsl.DispatchOutcome",
    "io.github.libtmux.scaladsl.Idempotence",
    "io.github.libtmux.scaladsl.EndReason",
    "io.github.libtmux.scaladsl.Notification",
    "io.github.libtmux.scaladsl.PaneSize",
    "io.github.libtmux.scaladsl.SessionSizing",
    "io.github.libtmux.scaladsl.WindowCollision",
    "io.github.libtmux.scaladsl.CaptureStart",
    "io.github.libtmux.scaladsl.CaptureEnd",
    "io.github.libtmux.scaladsl.TrailingSpace",
    "io.github.libtmux.scaladsl.Batch",
    "io.github.libtmux.scaladsl.CommandChain",
    "io.github.libtmux.scaladsl.catseffect.Batch",
    "io.github.libtmux.scaladsl.catseffect.CommandChain",
    "io.github.libtmux.scaladsl.catseffect.Instances",
    "io.github.libtmux.scaladsl.catseffect.Server",
    "io.github.libtmux.scaladsl.catseffect.Session",
    "io.github.libtmux.scaladsl.catseffect.Window",
    "io.github.libtmux.scaladsl.catseffect.Pane",
    "io.github.libtmux.scaladsl.catseffect.Client",
    "io.github.libtmux.scaladsl.catseffect.CapturedServer",
    "io.github.libtmux.scaladsl.catseffect.ClientAttachment",
    "io.github.libtmux.scaladsl.catseffect.Channel",
    "io.github.libtmux.scaladsl.catseffect.Hooks",
    "io.github.libtmux.scaladsl.catseffect.Options",
    "io.github.libtmux.scaladsl.catseffect.Shell",
    "io.github.libtmux.scaladsl.catseffect.Commands",
    "io.github.libtmux.scaladsl.catseffect.Buffers",
    "io.github.libtmux.scaladsl.catseffect.Environment",
    "io.github.libtmux.scaladsl.catseffect.MessageLog",
    "io.github.libtmux.scaladsl.catseffect.Prompt",
    "io.github.libtmux.scaladsl.catseffect.Keys",
    "io.github.libtmux.scaladsl.catseffect.ControlClient",
    "io.github.libtmux.scaladsl.catseffect.LiveView",
    "io.github.libtmux.scaladsl.catseffect.LiveView.Capture",
    "io.github.libtmux.scaladsl.catseffect.Observation"
  )

  private val TargetClasses = List(
    "io.github.libtmux.scaladsl.Batch",
    "io.github.libtmux.scaladsl.CommandChain",
    "io.github.libtmux.scaladsl.OptionKey",
    "io.github.libtmux.scaladsl.live.LiveView.Capture",
    "io.github.libtmux.scaladsl.live.LiveView.View",
    "io.github.libtmux.scaladsl.streaming.Observation",
    "io.github.libtmux.scaladsl.catseffect.Batch",
    "io.github.libtmux.scaladsl.catseffect.CommandChain",
    "io.github.libtmux.scaladsl.catseffect.Channel",
    "io.github.libtmux.scaladsl.catseffect.Server",
    "io.github.libtmux.scaladsl.catseffect.Session",
    "io.github.libtmux.scaladsl.catseffect.Window",
    "io.github.libtmux.scaladsl.catseffect.Pane",
    "io.github.libtmux.scaladsl.catseffect.Client",
    "io.github.libtmux.scaladsl.catseffect.Options",
    "io.github.libtmux.scaladsl.catseffect.Hooks",
    "io.github.libtmux.scaladsl.catseffect.Environment",
    "io.github.libtmux.scaladsl.catseffect.Buffers",
    "io.github.libtmux.scaladsl.catseffect.Commands",
    "io.github.libtmux.scaladsl.catseffect.MessageLog",
    "io.github.libtmux.scaladsl.catseffect.Prompt",
    "io.github.libtmux.scaladsl.catseffect.Keys",
    "io.github.libtmux.scaladsl.catseffect.Shell",
    "io.github.libtmux.scaladsl.catseffect.ControlClient",
    "io.github.libtmux.scaladsl.catseffect.LiveView",
    "io.github.libtmux.scaladsl.catseffect.LiveView.Capture",
    "io.github.libtmux.scaladsl.catseffect.Observation",
    "io.github.libtmux.scaladsl.catseffect.CapturedServer",
    "io.github.libtmux.scaladsl.catseffect.ClientAttachment",
    "io.github.libtmux.scaladsl.query.Fields.TextFieldBase",
    "io.github.libtmux.scaladsl.query.Fields.TextField",
    "io.github.libtmux.scaladsl.query.Fields.IdField",
    "io.github.libtmux.scaladsl.query.Fields.NumberFieldBase",
    "io.github.libtmux.scaladsl.query.Fields.NumberField",
    "io.github.libtmux.scaladsl.query.Fields.IndexField",
    "io.github.libtmux.scaladsl.query.Fields.FlagField",
    "io.github.libtmux.scaladsl.query.Fields.ToOneRef",
    "io.github.libtmux.scaladsl.query.Fields.ToManyRef"
  )

  private def memberNamesImpl(
      objectName: Expr[String]
  )(using quotes: Quotes): Expr[List[String]] = {
    import quotes.reflect.*
    val name = objectName.valueOrAbort
    val mod = Symbol.requiredModule(name)
    val names = mod.methodMembers
      .filter { m =>
        !m.flags.is(Flags.Private) &&
        !m.flags.is(Flags.Protected) &&
        !m.flags.is(Flags.Synthetic) &&
        !m.flags.is(Flags.Given) &&
        m.privateWithin.isEmpty &&
        !ExcludedMembers.contains(m.name)
      }
      .map(_.name)
      .distinct
      .sorted
    Expr(names)
  }

  private def classMemberNamesImpl(
      className: Expr[String]
  )(using quotes: Quotes): Expr[List[String]] = {
    import quotes.reflect.*
    val name = className.valueOrAbort
    val cls = Symbol.requiredClass(name)
    val names = cls.methodMembers
      .filter { m =>
        !m.flags.is(Flags.Private) &&
        !m.flags.is(Flags.Protected) &&
        !m.flags.is(Flags.Synthetic) &&
        !m.flags.is(Flags.Given) &&
        m.privateWithin.isEmpty &&
        !ExcludedMembers.contains(m.name)
      }
      .map(_.name)
      .distinct
      .sorted
    Expr(names)
  }

  private def packagePublicNamesImpl(
      pkgName: Expr[String]
  )(using quotes: Quotes): Expr[List[String]] = {
    import quotes.reflect.*
    val name = pkgName.valueOrAbort
    val pkg = Symbol.requiredPackage(name)
    def isTestSymbol(sym: Symbol): Boolean = {
      val segments = sym.fullName.split('.').toSet
      segments.contains("fixture") || segments.contains("outside") ||
      segments.exists(_.endsWith("Suite"))
    }
    def isPublic(s: Symbol): Boolean =
      !s.flags.is(Flags.Private) &&
        !s.flags.is(Flags.Protected) &&
        !s.flags.is(Flags.Synthetic) &&
        !s.flags.is(Flags.Package) &&
        !s.flags.is(Flags.Given) &&
        !s.isClassConstructor &&
        s.name != "<init>" &&
        s.privateWithin.isEmpty &&
        !s.name.contains("$") &&
        !isTestSymbol(s)
    val names = pkg.declarations.flatMap { s =>
      if s.flags.is(Flags.Module) && s.name.endsWith("$package") then
        s.declarations.filter(isPublic).map(_.name)
      else if isPublic(s) then List(s.name)
      else Nil
    }
    Expr(names.distinct.sorted)
  }

  private def leaksImpl(using quotes: Quotes): Expr[List[String]] = {
    import quotes.reflect.*

    def isTestSymbol(sym: Symbol): Boolean = {
      val segments = sym.fullName.split('.').toSet
      segments.contains("fixture") || segments.contains("outside") ||
      segments.exists(_.endsWith("Suite"))
    }

    def normName(sym: Symbol): String =
      sym.fullName
        .replace("$.", ".")
        .replaceAll("""[^.]+\$package\.""", "")

    def findForbidden(tpe: TypeRepr, banned: Set[String]): List[String] =
      tpe match {
        case ByNameType(inner) =>
          findForbidden(inner, banned)
        case AppliedType(tycon, args) =>
          findForbidden(tycon, banned) ++ args.flatMap(findForbidden(_, banned))
        case tr: TypeRef if tr.typeSymbol.flags.is(Flags.Opaque) =>
          val name = normName(tr.typeSymbol)
          if banned.contains(name) then List(name) else Nil
        case _ =>
          tpe.dealias match {
            case ByNameType(inner) =>
              findForbidden(inner, banned)
            case AppliedType(tycon, args) =>
              findForbidden(tycon, banned) ++ args.flatMap(
                findForbidden(_, banned)
              )
            case d @ TypeRef(_, _) if banned.contains(normName(d.typeSymbol)) =>
              List(normName(d.typeSymbol))
            case OrType(left, right) =>
              findForbidden(left, banned) ++ findForbidden(right, banned)
            case AndType(left, right) =>
              findForbidden(left, banned) ++ findForbidden(right, banned)
            case TypeBounds(lo, hi) =>
              findForbidden(lo, banned) ++ findForbidden(hi, banned)
            case MethodType(_, params, res) =>
              params.flatMap(findForbidden(_, banned)) ++ findForbidden(
                res,
                banned
              )
            case PolyType(_, _, res) => findForbidden(res, banned)
            case _                   => Nil
          }
      }

    def returnTypeOf(tpe: TypeRepr): TypeRepr = tpe match {
      case tr: TypeRef if tr.typeSymbol.flags.is(Flags.Opaque) => tr
      case ByNameType(inner)     => returnTypeOf(inner)
      case MethodType(_, _, res) => returnTypeOf(res)
      case PolyType(_, _, res)   => returnTypeOf(res)
      case _                     =>
        tpe.dealias match {
          case ByNameType(inner)     => returnTypeOf(inner)
          case MethodType(_, _, res) => returnTypeOf(res)
          case PolyType(_, _, res)   => returnTypeOf(res)
          case other                 => other
        }
    }

    def findForbiddenCats(
        tpe: TypeRepr,
        allowDirectSession: Boolean
    ): List[String] = {
      def check(t: TypeRepr): List[String] = t match {
        case ByNameType(inner)        => check(inner)
        case AppliedType(tycon, args) =>
          val tyconName = tycon match {
            case tr: TypeRef => normName(tr.typeSymbol)
            case _           => ""
          }
          // `Expr[direct.*]` is intentionally typed on phantom direct handles.
          if tyconName == "io.github.libtmux.scaladsl.query.Expr" then Nil
          else check(tycon) ++ args.flatMap(check)
        case tr: TypeRef if tr.typeSymbol.flags.is(Flags.Opaque) =>
          val nm = normName(tr.typeSymbol)
          if ForbiddenCatsReturnTypes.contains(nm) &&
            !(allowDirectSession && nm == "io.github.libtmux.scaladsl.Session")
          then List(nm)
          else Nil
        case _ =>
          t.dealias match {
            case ByNameType(inner)        => check(inner)
            case AppliedType(tycon, args) =>
              val tyconName = tycon match {
                case tr: TypeRef => normName(tr.typeSymbol)
                case _           => ""
              }
              if tyconName == "io.github.libtmux.scaladsl.query.Expr" then Nil
              else check(tycon) ++ args.flatMap(check)
            case d @ TypeRef(_, _) =>
              val nm = normName(d.typeSymbol)
              if ForbiddenCatsReturnTypes.contains(nm) &&
                !(allowDirectSession && nm == "io.github.libtmux.scaladsl.Session")
              then List(nm)
              else Nil
            case OrType(left, right)  => check(left) ++ check(right)
            case AndType(left, right) => check(left) ++ check(right)
            case TypeBounds(lo, hi)   => check(lo) ++ check(hi)
            case MethodType(_, ps, r) => ps.flatMap(check) ++ check(r)
            case PolyType(_, _, r)    => check(r)
            case _                    => Nil
          }
      }
      check(tpe)
    }

    def scan(name: String, sym: Symbol): List[String] = {
      val isCats = name.startsWith("io.github.libtmux.scaladsl.catseffect.")
      val members = sym.methodMembers.filter { m =>
        !isTestSymbol(m) &&
        !m.flags.is(Flags.Private) &&
        !m.flags.is(Flags.Protected) &&
        !m.flags.is(Flags.Synthetic) &&
        m.privateWithin.isEmpty &&
        !ExcludedMembers.contains(m.name)
      }
      members.flatMap { m =>
        val memberType = sym.typeRef.memberType(m)
        val rawBad = findForbidden(memberType, ForbiddenTypes)
        val retBad =
          if !m.flags.is(Flags.Given) then
            findForbidden(returnTypeOf(memberType), ForbiddenJavaReturnTypes) ++
              (if m.name != "apply" then
                 findForbidden(memberType, ForbiddenJavaReturnTypes)
               else Nil)
          else Nil
        val catsBad =
          if isCats && m.name != "underlying" && !m.flags.is(Flags.Given) then
            findForbidden(returnTypeOf(memberType), ForbiddenCatsReturnTypes) ++
              findForbiddenCats(
                memberType,
                AllowedCatsDirectSessionParams.contains((name, m.name))
              )
          else Nil
        val bad = (rawBad ++ retBad ++ catsBad).distinct
        if bad.isEmpty then Nil
        else List(s"$name.${m.name}: ${bad.mkString(", ")}")
      }
    }

    val fromObjects =
      TargetObjects.flatMap(name => scan(name, Symbol.requiredModule(name)))
    val fromClasses =
      TargetClasses.flatMap(name => scan(name, Symbol.requiredClass(name)))

    Expr((fromObjects ++ fromClasses).distinct.sorted)
  }
}
