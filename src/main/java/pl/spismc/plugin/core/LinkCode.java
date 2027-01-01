package pl.spismc.plugin.core;

/** Kod, którym gracz loguje się na stronie. Nie wolno go zapisywać w logach. */
public final class LinkCode {
    public enum Result {CODE, NOT_PREMIUM, BEDROCK, BAD_PLAYER, NOT_APPROVED, UNKNOWN_TOKEN, ERROR}

    public final Result result;
    public final String code;
    /** Strona logowania z wpisanym już kodem. */
    public final String url;

    LinkCode(Result result, String code, String url) {
        boolean fine = result != Result.CODE || code.matches("[A-Z0-9-]{4,16}"); // trafia do tekstu z tagami
        this.result = fine ? result : Result.ERROR;
        this.code = fine ? code : "";
        this.url = Answer.safeUrl(url);
    }

    public static LinkCode of(Result result) {
        return new LinkCode(result, "", "");
    }
}
