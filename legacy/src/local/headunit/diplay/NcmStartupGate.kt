package local.headunit.diplay

import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@PublishedApi
internal const val NCM_PRE_SESSION_SCAN_INTERVAL_MS = 20L

/** Hold outbound traffic until the CarPlay start message is on the control channel.
 * Closing must wake an unauthenticated session without releasing a packet. */
class NcmStartupGate {
 private val warmup=CountDownLatch(1)
 private val ready=CountDownLatch(1)
 private val closed=AtomicBoolean(false)
 fun startWarmup():Boolean {if(closed.get())return false;warmup.countDown();return !closed.get()}
 fun start():Boolean {if(closed.get())return false;warmup.countDown();ready.countDown();return !closed.get()}
 fun close(){closed.set(true);warmup.countDown();ready.countDown()}
 fun awaitWarmup():Boolean {warmup.await();return !closed.get()}
 fun awaitReady():Boolean {ready.await();return !closed.get()}
 fun awaitReady(timeoutMillis: Long): Boolean = ready.await(timeoutMillis, TimeUnit.MILLISECONDS) && !closed.get()
 fun isReady():Boolean = ready.count==0L&&!closed.get()
 fun await():Boolean = awaitReady()
}

/** Owned by the NCM transmit worker. Hold ordinary frames while looking past the
 * first multicast report for one permitted neighbor-discovery warmup. */
internal class NcmStartupTransmitQueue {
 private val deferred = ArrayDeque<ByteArray>()
 private var warmupAttempted = false
 val canReadForWarmup: Boolean get() = !warmupAttempted && deferred.size < MAX_DEFERRED_FRAMES

 sealed interface Action {
  data object Send : Action
  data object Hold : Action
  data class Warmup(val kind: String) : Action
 }

 fun pollReady(ready: Boolean): ByteArray? = if (ready) deferred.pollFirst() else null

 inline fun readNative(ready: Boolean, pollMillis: Int, gate: NcmStartupGate, read: (Int) -> Int): Int {
  if (ready || deferred.isEmpty()) return read(pollMillis)
  // A native dequeue cannot see the control-channel latch. Sample the native queue
  // and wait on the latch so already held frames can leave as soon as 0x4301 flushes.
  val count = read(0)
  if (count == 0) gate.awaitReady(NCM_PRE_SESSION_SCAN_INTERVAL_MS)
  return count
 }

 fun acceptNative(frame: ByteArray, count: Int, ready: Boolean): Action {
  if (ready && deferred.isEmpty()) return Action.Send
  if (!ready && canReadForWarmup) {
   val kind = StartupUsbWrite.neighborDiscoveryKind(frame, 0, count)
   if (kind != null) {
    warmupAttempted = true
    return Action.Warmup(kind)
   }
  }
  defer(frame, count)
  return Action.Hold
 }

 fun defer(frame: ByteArray, count: Int) {
  check(deferred.size < MAX_DEFERRED_FRAMES)
  deferred.addLast(frame.copyOf(count))
 }

 fun retryFirst(frame: ByteArray, count: Int) {
  check(deferred.size < MAX_DEFERRED_FRAMES)
  deferred.addFirst(frame.copyOf(count))
 }

 private companion object {
  const val MAX_DEFERRED_FRAMES = 8
 }
}
