package io.github.libtmux.scaladsl.catseffect

import cats.effect.{Async, Resource}
import cats.effect.kernel.Poll
import cats.effect.std.{Semaphore, Supervisor}
import cats.syntax.all.*
import io.github.libtmux.exception.ServerClosedException
import io.github.libtmux.transport.DispatchOutcome as JavaDispatchOutcome
import java.util.concurrent.atomic.AtomicBoolean

/** Admits, runs, and cancels blocking Java calls.
  *
  * Cancellation stays `Canceled`. A call already handed to tmux may still have
  * run; the Java transport reports that as `DispatchOutcome.UNKNOWN` to the
  * `OperationObserver` in the server's configuration.
  */
private[catseffect] final class Execution[F[_]] private[catseffect] (
    total: Semaphore[F],
    waiters: Option[Semaphore[F]],
    supervisor: Supervisor[F],
    closed: AtomicBoolean
)(using F: Async[F]) {
  private[catseffect] val async: Async[F] = F

  private[catseffect] def queuedCount: F[Long] =
    total.count.map(c => if (c < 0L) -c else 0L)

  private[catseffect] def delay[A](thunk: => A): F[A] = F.delay(thunk)

  private[catseffect] def delayIfOpen[A](thunk: => A): F[A] =
    refuseClosed *> F.delay(thunk)

  def apply[A](operation: => A): F[A] =
    F.delay(new AtomicBoolean(false)).flatMap { entered =>
      supervise(
        entered,
        total.permit.use(_ => runBlocking(entered, operation))
      )
    }

  def waiting[A](operation: => A): F[A] =
    refuseClosed *> (waiters match {
      case None =>
        F.raiseError(
          new IllegalStateException(
            "shared waits require capacity of at least two calls"
          )
        )
      case Some(permits) =>
        // A queued waiter must not consume the permit needed for its signal.
        F.delay(new AtomicBoolean(false)).flatMap { entered =>
          supervise(
            entered,
            permits.permit
              .use(_ => total.permit.use(_ => runBlocking(entered, operation)))
          )
        }
    })

  // Single-shot `interruptible` is deliberate: Java's ProcessTransport and
  // control shutdown run cleanup inside `catch (InterruptedException)`, and
  // repeated interrupts (`interruptibleMany`) could disrupt that teardown.
  private def runBlocking[A](entered: AtomicBoolean, operation: => A): F[A] =
    F.interruptible {
      entered.set(true)
      operation
    }

  // The supervisor cancels a call when the scope closes. A caller that can be
  // canceled is canceled with it; one that masked cancellation cannot be, so it
  // gets the closed scope as an error instead of waiting forever.
  private def supervise[A](entered: AtomicBoolean, operation: F[A]): F[A] =
    F.uncancelable { poll =>
      refuseClosed *> supervisor
        .supervise(operation)
        .handleErrorWith {
          case _: IllegalStateException if closed.get() =>
            F.raiseError(closedScope)
          case e =>
            F.raiseError(e)
        }
        .flatMap { fiber =>
          F.onCancel(poll(fiber.join), fiber.cancel)
            .flatMap(_.embed(asCancel(poll, entered)))
        }
    }

  private def asCancel[A](poll: Poll[F], entered: AtomicBoolean): F[A] =
    poll(F.canceled) *> F.delay {
      val outcome =
        if (entered.get()) JavaDispatchOutcome.UNKNOWN
        else JavaDispatchOutcome.NOT_DISPATCHED
      throw new ServerClosedException("Scala scope is closed", outcome)
    }

  private def refuseClosed: F[Unit] =
    F.delay {
      if (closed.get()) throw closedScope
    }

  private def closedScope =
    new ServerClosedException(
      "Scala scope is closed",
      JavaDispatchOutcome.NOT_DISPATCHED
    )
}

private[catseffect] object Execution {
  private[catseffect] def validateCapacity[F[_]: Async](
      maxConcurrentCalls: Int
  ): Resource[F, Unit] =
    Resource.eval(
      Async[F].delay(
        require(
          maxConcurrentCalls >= 1,
          "maxConcurrentCalls must be positive"
        )
      )
    )

  def resource[F[_]: Async](capacity: Int): Resource[F, Execution[F]] = {
    val F = Async[F]
    for {
      _ <- validateCapacity(capacity)
      total <- Resource.eval(Semaphore[F](capacity.toLong))
      waiters <- Resource.eval(
        if (capacity == 1) F.pure(Option.empty[Semaphore[F]])
        else Semaphore[F](capacity.toLong - 1).map(Some(_))
      )
      // `await = false` cancels in-flight blocking fibers immediately on scope
      // teardown and relies on interruptible cancellation (without waiting for
      // non-interruptible child processes to exit on their own) before closing
      // the Java client.
      supervisor <- Supervisor[F](await = false)
      closed <- Resource.make(F.delay(new AtomicBoolean(false)))(flag =>
        F.delay(flag.set(true))
      )
    } yield new Execution(total, waiters, supervisor, closed)
  }
}
