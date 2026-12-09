package tv.zumros.app.core.sync

import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.channels.StreamBackup

/**
 * The edits that turned [base] into these prefs, replayed on [onto]: what to keep when a sync
 * that started from [base] returns [onto] after the user edited meanwhile.
 *
 * Needed because a sync records every difference between the device's prefs and the synced
 * document as a local edit. Prefs that missed what a sync brought would undo it on the next sync.
 */
fun LineupPrefs.rebase(base: LineupPrefs, onto: LineupPrefs): LineupPrefs {
    if (this == base) return onto
    val backups = LinkedHashMap<String, List<StreamBackup>>(onto.backups)
    (base.backups.keys + this.backups.keys).forEach { key ->
        val edited = this.backups[key]
        if (edited != base.backups[key]) {
            if (edited.isNullOrEmpty()) backups.remove(key) else backups[key] = edited
        }
    }
    return LineupPrefs(
        numbers = if (numbers != base.numbers) numbers else onto.numbers,
        favorites = replay(base.favorites, favorites, onto.favorites),
        hidden = replay(base.hidden, hidden, onto.hidden),
        backups = backups,
    )
}

private fun replay(base: Set<String>, edited: Set<String>, onto: Set<String>): Set<String> {
    if (edited == base) return onto
    val result = LinkedHashSet(onto)
    edited.forEach { if (it !in base) result.add(it) }
    base.forEach { if (it !in edited) result.remove(it) }
    return result
}
