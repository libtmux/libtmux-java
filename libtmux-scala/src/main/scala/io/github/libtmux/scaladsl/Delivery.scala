package io.github.libtmux.scaladsl

import io.github.libtmux.control.Delivery as JavaDelivery

/** Raised when a stream or [[Delivery.kept]] encounters a [[Delivery.Gap]]
  * reporting dropped events.
  *
  * @param missed
  *   number of dropped events reported by the gap
  */
final class ObservationGapException(val missed: Long)
    extends IllegalStateException(s"observation dropped $missed event(s)")

/** One step in a control subscription: either an event that survived, or a gap
  * reporting how many events were discarded before it.
  */
enum Delivery[+A] derives CanEqual {
  case Event(value: A)
  case Gap(missed: Long)

  /** The event value when this step is [[Delivery.Event]], or `None` for a gap.
    */
  def toOption: Option[A] = this match {
    case Event(value) => Some(value)
    case Gap(_)       => None
  }

  /** The event value when this step is [[Delivery.Event]], or `default`
    * evaluated lazily for a gap.
    */
  def getOrElse[B >: A](default: => B): B = this match {
    case Event(value) => value
    case Gap(_)       => default
  }

  /** The event value if this step is [[Delivery.Event]].
    *
    * @throws ObservationGapException
    *   if this step is a gap
    */
  def kept: A = this match {
    case Event(value) => value
    case Gap(missed)  => throw new ObservationGapException(missed)
  }

  /** Whether this step carries an event value. */
  def isEvent: Boolean = this match {
    case Event(_) => true
    case Gap(_)   => false
  }

  /** Whether this step reports dropped events. */
  def isGap: Boolean = this match {
    case Event(_) => false
    case Gap(_)   => true
  }

  /** Converts this step to `Right(value)` for an event or `Left(missed)` for a
    * gap.
    */
  def toEither: Either[Long, A] = this match {
    case Event(value) => Right(value)
    case Gap(missed)  => Left(missed)
  }

  /** Transforms an event value while leaving gaps unchanged. */
  def map[B](f: A => B): Delivery[B] = this match {
    case Event(value) => Event(f(value))
    case Gap(missed)  => Gap(missed)
  }

  /** Chains another [[Delivery]] when this step is an event, preserving any gap
    * unchanged.
    */
  def flatMap[B](f: A => Delivery[B]): Delivery[B] = this match {
    case Event(value) => f(value)
    case Gap(missed)  => Gap(missed)
  }

  /** Reduces either branch of this delivery. */
  def fold[B](onGap: Long => B)(onEvent: A => B): B = this match {
    case Event(value) => onEvent(value)
    case Gap(missed)  => onGap(missed)
  }
}

object Delivery {
  private[scaladsl] def wrap[A](java: JavaDelivery[A]): Delivery[A] =
    java match {
      case gap: JavaDelivery.Gap[?]  => Gap(gap.missed())
      case ev: JavaDelivery.Event[?] => Event(JavaDelivery.kept(ev))
    }

  private[scaladsl] def wrapMapped[J, A](
      java: JavaDelivery[J],
      f: J => A
  ): Delivery[A] =
    java match {
      case gap: JavaDelivery.Gap[?]  => Gap(gap.missed())
      case ev: JavaDelivery.Event[?] => Event(f(JavaDelivery.kept(ev)))
    }
}
