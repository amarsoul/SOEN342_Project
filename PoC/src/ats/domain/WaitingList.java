package ats.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

// the registry of the waiting list entries (all statuses: the history is kept). Entries are found by
// their database id, the stable identifier of CO30-CO34.
public class WaitingList {

    // CO29 order: Urgent, then High, then Routine; equal priorities by oldest dateRequested; then by id
    // (entries requested in the same second keep the order in which they were saved)
    public static final Comparator<WaitingListEntry> RANKING = Comparator
            .comparingInt(WaitingListEntry::priorityRank)
            .thenComparing(WaitingListEntry::getDateRequested)
            .thenComparing(w -> w.getDbId() == null ? Long.MAX_VALUE : w.getDbId());

    private final List<WaitingListEntry> entries = new ArrayList<>();

    // a stored entry (loaded, or saved just now); it must have its database id
    public void register(WaitingListEntry w) {
        if (w.getDbId() == null) {
            throw new DomainException("only a saved waiting list entry is registered");
        }
        if (find(w.getDbId()) != null) {
            throw new DomainException("waiting list entry " + w.getDbId() + " is already registered");
        }
        entries.add(w);
    }

    // the entry with this id, or null
    public WaitingListEntry find(long id) {
        for (WaitingListEntry w : entries) {
            if (w.getDbId() == id) {
                return w;
            }
        }
        return null;
    }

    public List<WaitingListEntry> forPatient(Patient p) {
        return entries.stream().filter(w -> w.concerns(p)).sorted(RANKING).toList();
    }

    // Waiting and Offered entries, in ranking order
    public List<WaitingListEntry> active() {
        return entries.stream().filter(WaitingListEntry::isActive).sorted(RANKING).toList();
    }

    // CO29: the Waiting entries whose criteria match ts, ranked
    public List<WaitingListEntry> eligibleFor(TimeSlot ts, ServiceType freedService) {
        return entries.stream().filter(w -> w.isEligibleFor(ts, freedService)).sorted(RANKING).toList();
    }

    // CO30: the first eligible entry that has not been skipped (skipped = ids that already received an
    // unanswered offer of ts in this session), or null
    public WaitingListEntry nextToOffer(TimeSlot ts, ServiceType freedService, Collection<Long> skipped) {
        for (WaitingListEntry w : eligibleFor(ts, freedService)) {
            if (!skipped.contains(w.getDbId())) {
                return w;
            }
        }
        return null;
    }

    public List<WaitingListEntry> getAll() {
        return entries;
    }
}
