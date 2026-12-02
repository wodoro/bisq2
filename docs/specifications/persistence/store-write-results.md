# Store write results

A successful persistence result means that the serialized store replaced the current store file.
Serialization, temporary-file writes, and replacement failures must report failure to the caller.
An asynchronous write completes exceptionally on failure. A persistence client reports `false`
when its asynchronous write fails. Persisting all clients succeeds only if every client succeeds.

## Replacement of the store file

A write must not remove or move the current store file before the new file replaces it. The writer
first writes the complete new store to a temporary file. A backup copies the current file. Then one
rename replaces the current file with the temporary file, atomically where the file system supports
it. At every moment the store path therefore names either the previous or the new complete store.

Reason: the reader treats a missing store file as a new, empty store. If a write removed the current
file first, a failed rename or a stop of the process between the two steps would make the next start
begin with an empty store, although a backup exists. For the oracle this loses witness bindings.

## Failed writes

Domain services must not treat a failed write as a committed state transition. In particular, an
oracle must persist a witness binding before publishing the corresponding authorization. Otherwise
a restart could forget the binding and allow the same witness to authorize another profile.

Failure messages identify the store path and cause. They must not print the store contents, which
can include private keys and account data. The node logs a failed write where it happens, once, as
an error with the store path. For a file system error the log contains its message, which names a
path and the error of the operating system. For another cause, for example a failed serialization,
it contains only the type and the stack trace, because the message can contain values of the store.
An owner which waits for its write and throws or logs its failure itself does the same.

A persistence client which limits its write rate keeps a failed state as unsaved, as it keeps a state
whose write it skipped because of the rate limit. Its next write, or the write at shutdown, writes the
state again. A failure while the client copies its store for a write counts as a failed write: the
client logs it as described above, keeps the state as unsaved, and its later writes run as usual. A
client without drop handles a failed write and a failed copy in the same way (see below).

Reason: a persistence client reports a failed asynchronous write only as the result `false`, without
the cause, and most callers do not read the result. Without the log entry, a node with a full disk
runs on with data which it does not save, and nothing shows why the data is missing after the next
start.

Reason for the failed copy: the client copies the store in the thread which asks for the write, while
other threads can change the store. Before this rule, a copy which threw left the client marked as
writing, so it dropped every later write of the store until shutdown.

Reason for the unsaved state: the write at shutdown runs only when the client knows that its state is
not on disk. Before this rule a failed write did not count as unsaved, so a change after which the
user changed nothing else in that store, for example a new payment account, was lost at the next
start when a write failed once, for example because a sync tool locked the file.

## Writes without drop

A persistence client without drop (`WriteWithoutDropPersistenceClient`) never skips a write which a
caller asks for. A call while no write of the store runs or waits starts a write. A call while a
write runs or waits joins the one waiting write, which starts when the running write ends. So at
most one write of the store runs and at most one waits, and a burst of calls causes at most two
writes. The result of a call is `true` only after a write succeeded whose copy of the store was
taken after the call.

1. The client copies the store when the write starts, not when the call arrives. For a call while
   no write runs or waits and outside the interval of rule 3, this is the calling thread. For a
   waiting write it is the thread which ends the previous write, normally the persistence thread,
   or the thread of the timer which ends the interval. So the client is only for stores whose copy
   is a thread-safe shallow copy: the copy fixes which elements the store holds, and the write
   serializes the elements as they are when it runs.
2. The client shares no lock with a caller. Its own lock guards only its state and is not held while
   it copies the store, starts a write, completes a result or runs code of a caller. A second lock of
   the client is held only from the copy of the store to the submit of its write, so that the
   persistence thread gets the copies in the order in which they were taken. It covers no wait for a
   write and no code of a caller. A call under a lock of the caller, for example the lock of a trade
   protocol, returns without waiting for a write. It can wait for a copy and a submit of each ordered
   write which another thread started before it, at shutdown the copy of the hook.
3. Two writes of the store start at least one second apart. A write which would start earlier waits
   for the rest of that interval, and the calls meanwhile join it. A first call after a quiet second
   starts its write at once.
4. A failed write or a failed copy keeps the state as unsaved and completes the result of the write
   with `false`; the waiting write still starts. A later successful write clears the unsaved state.
   The write at shutdown runs when the state is unsaved or a write runs or waits, also an ordered
   write of the owner of the store (rule 5). The persistence thread does not keep the JVM alive, so
   a write which still runs at shutdown may not end. The write at shutdown goes to the persistence
   thread and waits for it, for at most ten seconds, so it follows every write of the store whose
   copy was taken before it, also one which runs or waits there. If the persistence thread takes no
   more writes, or does not reach the write within that time, the hook writes on its own thread.
   That write is not provably the last one: if the persistence thread goes on after the timeout, it
   writes the older copies which were queued before the queued copy of the hook, and if the JVM ends
   between such a copy and the copy of the hook, the older copy stays on disk. For the trade stores
   it differs only in which trades the store holds. The hook cannot wait for a stuck persistence
   thread, so this remains. The ten seconds bound the wait for the persistence thread, not that
   write: a write of a store holds the lock of the file writer of that store, so if the persistence
   thread hangs in a write of the same store, for example on a hung disk, the write of the hook
   waits for it without a bound, and the JVM does not end until that write ends.
5. The owner of the store writes it outside the waiting write only with an ordered write
   (`persistOrdered`). It copies the store and submits the write under the second lock of rule 2,
   and the write at shutdown counts it until it ends. So a copy of the client taken before it is
   written before it, and the write at shutdown follows it. The owner gets the written copy and can
   wait for the write. An owner which needs the copy under a lock of its own, for example the lock
   of a trade protocol, calls it under that lock, in the same order as a call of the client under
   that lock.

"Without drop" means that no state which a caller asks to write is skipped. It does not mean that
the state is on disk before the caller goes on: a call returns before its write, and the write can
start up to one interval later. After a kill or a crash, the file can hold a state from before a
step whose effect already left the node, for example a message to the trade peer. This was the case
with the rate limited client as well, and for longer. The client is not a write-ahead log. A step
which must have its state on disk before its effect waits for the result of its own write, as the
MuSig trade service does for the deposit signing marker and for the taker's signed trade before it
publishes the deposit transaction (see "Trade stores").

Limitation: the client does not retry a failed write by itself. The unsaved state reaches the disk
with the next call or the write at shutdown, and a kill or a crash before that loses it. This is the
case with the rate limited client as well. A write fails mostly for a lasting cause, such as a full
disk or a missing permission, for which an immediate retry fails again and logs again. What would
remove it: a retry of a failed write after a delay which grows with each failure. Who decides: the
developers.

Reason: the rate limit skips a call within one second of the last write and a call while a write
runs. A store which only changes when the trade protocol acts, for example on a message of the
peer, often gets no later call, so the skipped state reached the disk only at shutdown, and a kill
or a crash lost it (bisq2#5126, `trade-store-dropped-write`). A write which joins the waiting write
costs at most one extra write for each burst, and backups are named by the minute, so the number of
backup files does not grow with the number of writes.

Reason for the interval: the trade protocols ask for a write after each event, also after an event
which they ignore or drop, and the peer of a trade can send any number of messages with other message
IDs. Without the interval, such messages would cause one write of the whole store after the other,
and all stores share one persistence thread. With a store of 200 trades (about 0.5 MB), one write
took about 6 ms in a measurement, so a peer could cause more than 100 writes per second. The interval
keeps the bound of the rate limit, one write per second, without dropping a state. The cost is that
the second change within a second reaches the disk up to one second later.

Reason for the write at shutdown on the persistence thread: all stores share that thread, so a
write of the client can still wait there behind the writes of other stores when the JVM shuts down.
Its copy is older than the copy of the hook. A write on the thread of the hook would come first, and
the older copy would then replace it on disk. The same holds for a write whose copy is taken and not
yet submitted when the hook runs, so the copy and the submit of a write are under one lock, and the
hook takes its copy only after such a write is queued. An ordered write of the owner (rule 5) is
under the same lock. The hook also runs while only such a write runs or waits: the client then knows
of no unsaved state, so without that count the hook would write nothing, and the JVM could end
before that write ran.

Reason for the copy when the write starts: a copy taken when the call arrives and written later
could be older than a call which joins it. Then the result `true` would not mean that the state of
the call is on disk.

Status: decided on the MuSig feature branch, pending upstream ratification.

## Trade stores

The MuSig and the Bisq Easy trade services write their stores with a client without drop. The
Bisq Easy trade service has no other write of its store. The MuSig trade service also writes it with
ordered writes (rule 5): the write of the deposit signing marker and the write before the taker
publishes the deposit transaction, which wait for their result (bisq-musig ADR-0009 D4), the write of a close
or of a load which removed key and signature material, and the write after the deletion of the
backups (`closed-trades.md` rule 13). The copy of the two writes which wait is taken under the
monitor of the trade protocol, so the service calls the ordered write under that monitor. After each
of these writes, the service also asks the client for a write and does not wait for it.

The two writes which wait survive the end of the process, not a power loss: no write of a store is
forced to the device. This holds for the marker, for the message C and the own signatures which the
maker writes ahead with it, and for the taker's signed trade
(`trade/mu-sig/step-failures.md` rules 1, 3 and 24a).

Reason for the ordered writes: a copy which the client took before such a write could otherwise be
written after it. Then the file would hold an older set of trades, for example a closed trade as an
open trade with its key material, and at shutdown the hook would not follow it. With the order, a
copy of the client taken before the write is written before it, and a copy taken after it is newer.

Reason for the write of the client after an ordered write: after a failed ordered write, the client
gets the state as unsaved. The service hands a failed write of a close or a load to the client, and
a failed write which a step waits for fails that step, which the trade protocol then handles in
`Fsm.handle`, which asks the client for a write after each event. If a write of the client stored
the marker meanwhile, that write removes it from the file again after the service took it back.
After a successful ordered write, the write of the client is not needed for the order any more. It
costs one write for each ordered write, which are rare; removing it is left to a separate change.

The copies differ only in which trades the store holds: its open trades, the IDs of the trades it
used and its closed trades. All copies are shallow, and the write serializes the trades as they are
when it runs, so the fields of a trade are never older than at the copy.

Status: decided on the MuSig feature branch, pending upstream ratification. The Bisq
Easy trade service adopts the client in a commit of its own, so that upstream can take or leave it
separately.

## Own MuSig offers store

`MyMuSigOffersService` writes the own MuSig offers, their activated flags and their trigger prices
with a client without drop. A deactivation and a removal of an own offer are also written at once
with an ordered write (rule 5), and a failed ordered write is handed to the client. The service does
not wait for the write, as the callers hold its lock and can hold the lock of the trigger price
evaluation.

Reason: a deactivation or a removal which a rate limit skipped and a kill or a crash then lost came
back at the next start as an activated offer. The start publishes the activated own offers again,
so takers could take an offer which the maker had deactivated or removed. Both are rare actions of
the maker or of the trigger price evaluation, so a write for each costs little. The other changes
of the store can wait for the write interval: a lost activation leaves the offer deactivated. A
kill or a crash before the persistence thread runs the write still loses the change
(`offer/mu-sig/trigger-price.md` rule 9).

## Skipped writes of the settings

The settings write a state which their rate limit skipped one rate period later (one second), also
when the user changes nothing else. A change within that period is part of the same write. If a write
still runs at the end of the period, the settings try again one period later. After the settings
service has shut down, only the write at shutdown writes a skipped state.

Reason: the settings are user data, and one user action often changes two settings at once. A market
selection of the MuSig offerbook sets the selected market and the last market of its type. The rate
limit skipped the second write, and before this rule only the next change or the write at shutdown
wrote it. A kill, a crash or a forced quit skips the write at shutdown, so the last market or a new
favourite was missing at the next start (#4408). A kill within the rate period still loses the last
change; a write without rate limit for each change would close this gap at the cost of one write of
the store for each change, for example for each step of a slider.

These rules do not change the persisted format. They describe completion of a write, not a
guarantee of durability against loss of power or storage hardware failure.
