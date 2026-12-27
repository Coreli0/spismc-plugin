package pl.spismc.plugin.core;

/** Dane gracza dla PlaceholderAPI. */
public final class PlayerInfo {
    public final int votes;
    /** Od kiedy można znowu zagłosować, czas unix w sekundach według zegara tego serwera. */
    public final long next;

    public PlayerInfo(int votes, long next) {
        this.votes = votes;
        this.next = next;
    }
}
