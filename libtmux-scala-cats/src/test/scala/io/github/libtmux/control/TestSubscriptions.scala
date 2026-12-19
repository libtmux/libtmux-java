package io.github.libtmux.control

private[libtmux] object TestSubscriptions {
  def endedWithoutCause(
      reason: EventSubscription.EndReason
  ): EventSubscription[String] = {
    val subscription = new EventSubscription[String](4, _ => ())
    subscription.end(null, reason)
    subscription
  }

  def finished(): EventSubscription[String] = {
    val subscription = new EventSubscription[String](4, _ => ())
    subscription.finish()
    subscription
  }

  def closed(): EventSubscription[String] = {
    val subscription = new EventSubscription[String](4, _ => ())
    subscription.close()
    subscription
  }
}
