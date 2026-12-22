package io.github.libtmux.scaladsl.query

import io.github.libtmux.exception.CardinalityException

/** Lossless Scala ADT mirror of
  * [[io.github.libtmux.exception.CardinalityException CardinalityException]],
  * preserving the match count on `MultipleMatches`.
  */
enum CardinalityError derives CanEqual {
  case NoMatch
  case MultipleMatches(atLeast: Int)
}

object CardinalityError {

  /** Maps a Java `CardinalityException` to its lossless Scala ADT leaf. */
  def from(e: CardinalityException): CardinalityError = e match {
    case _: CardinalityException.NoMatch            => CardinalityError.NoMatch
    case many: CardinalityException.MultipleMatches =>
      CardinalityError.MultipleMatches(many.atLeast())
  }
}

extension [A](values: IterableOnce[A]) {

  /** The single match, or a failure naming which way the count was wrong.
    * Single-pass: mirrors `Selections.exactlyOne`'s early exit, stopping at the
    * second match.
    */
  def exactlyOne: Either[CardinalityError, A] = {
    val it = values.iterator
    if (!it.hasNext) Left(CardinalityError.NoMatch)
    else {
      val first = it.next()
      if (it.hasNext) Left(CardinalityError.MultipleMatches(atLeast = 2))
      else Right(first)
    }
  }

  /** The single match if there is one, `None` if there is none — still a
    * failure for several.
    */
  def atMostOne: Either[CardinalityError, Option[A]] = {
    val it = values.iterator
    if (!it.hasNext) Right(None)
    else {
      val first = it.next()
      if (it.hasNext) Left(CardinalityError.MultipleMatches(atLeast = 2))
      else Right(Some(first))
    }
  }
}
