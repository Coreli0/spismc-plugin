package pl.spismc.plugin.core;

/** Wynik próby odebrania nagrody. */
public final class Answer {
    public enum Result {REDEEMED, ALREADY, NOT_VOTED, UNKNOWN_TOKEN, ERROR}

    public final Result result;
    /** Kiedy oddano głos, czas unix w sekundach. */
    public final long votedAt;
    /** Za ile sekund można zagłosować znowu. */
    public final long left;
    public final String voteUrl;

    public Answer(Result result, long votedAt, long left, String voteUrl) {
        this.result = result;
        this.votedAt = votedAt;
        this.left = Math.max(0, left);
        this.voteUrl = safeUrl(voteUrl);
    }

    public static Answer of(Result result) {
        return new Answer(result, 0, 0, "");
    }

    /** Adres trafia do klikalnego tekstu, więc nie może z niego wyjść. */
    private static String safeUrl(String url) {
        return url != null && url.matches("https?://[^\\s'\"<>\\\\§&]{1,200}") ? url : "https://spismc.pl";
    }
}
