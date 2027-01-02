// How a client keeps what it did in its own copy apart from answers that were sent before the server knew of it. Both of these belong to a client.
#pragma once

#include <atomic>
#include <cstdint>

namespace stonebreak::net {

// Numbers for what the client has already done in its copy of the inventory: placing, dropping, shooting, eating, clicks on slots. A sync says the
// last one the server knew of. One of these for all sessions of a program: no number may come twice for a block. Take one only for a packet that is
// sent, or every later sync looks old. Any thread.
class SlotIntents {
public:
    // For something the server does not always answer with a sync. Never 0, which means no number.
    int32_t next() {
        last_unanswered_ = true;
        return advance();
    }
    // For something it does.
    int32_t next_answered() {
        last_unanswered_ = false;
        return advance();
    }

    // Whether a client that left out an old sync has to ask for a new one.
    bool skipped_sync_needs_resync() const { return last_unanswered_; }

    // Another server never acknowledges what this one was sent.
    void session_started() { session_floor_ = last_.load(); }

    // Whether a sync with this number knows of everything that was sent.
    bool current(int32_t ack) const {
        const int32_t last = last_;
        return last == session_floor_ || ack >= last;
    }

private:
    int32_t advance() {
        int32_t last = last_;
        int32_t next = 0;
        do next = last == INT32_MAX ? 1 : last + 1;
        while (!last_.compare_exchange_weak(last, next));
        return next;
    }

    std::atomic<int32_t> last_{0};
    std::atomic<int32_t> session_floor_{0};
    std::atomic<bool> last_unanswered_{false};
};

// Numbers for PlayerPrefsC2S. The points left in a ProgressS2C were counted from the report it answers, so they only hold when that was the last
// report and the player has spent nothing since; otherwise a point could be spent twice. Level and experience always hold. One thread.
class PrefsSequencer {
public:
    // `ledger`: the version of what was spent, as the report has it.
    int32_t next(int32_t ledger) {
        ledger_at_last_ = ledger;
        return ++last_;
    }
    int32_t last() const { return last_; }  // 0: none yet

    bool pools_current(int32_t ack, int32_t ledger) const { return last_ == 0 || (ack >= last_ && ledger == ledger_at_last_); }

private:
    int32_t last_ = 0;
    int32_t ledger_at_last_ = 0;
};

}  // namespace stonebreak::net
