# SpisMC, plugin z nagrodami za głosy

Gracz głosuje na [spismc.pl](https://spismc.pl), wpisuje w grze `/spismc zaglosuj` i dostaje nagrodę.
Jeden plik jar działa na Paperze, Spigocie i Purpurze od 1.8.8, na Folii, Velocity, BungeeCordzie i Waterfallu.

## Instalacja

**Jeden serwer:** wrzuć `SpisMC-1.0.0.jar` do `plugins`, uruchom serwer i wpisz w grze `/spismc zaglosuj`.
Powstanie `plugins/SpisMC/token.txt`. Jego treść wklej na stronie przy dodawaniu serwera.

**Serwery za proxy:** wrzuć ten sam plik na proxy i na każdy serwer. Na serwerach ustaw `proxy_mode: true`.
Token powstanie tylko na proxy, w `plugins/spismc/token.txt` (Velocity) albo `plugins/SpisMC/token.txt` (BungeeCord).

Token jest jak hasło. Kto go ma, może odbierać nagrody za głosy na Twój serwer.

## Komendy

| Komenda | Gdzie | Co robi |
| --- | --- | --- |
| `/spismc zaglosuj` | serwer | Sprawdza głos i wydaje nagrodę. Bez głosu podaje link do głosowania |
| `/spismc reload` | serwer | Wczytuje `config.yml` od nowa |
| `/spismc weryfikuj` | serwer | Tworzy token, jeśli go nie ma, i na 10 minut pokazuje w MOTD kod dla strony |
| `/spismcproxy reload`, `/spismcproxy weryfikuj` | proxy | To samo dla proxy |

Komendy administratora wymagają uprawnienia `spismc.admin`. Na serwerze mają je operatorzy.

`weryfikuj` zwykle nie jest potrzebne, bo plugin rozpoznaje zapytanie strony. Przydaje się na Spigocie
starszym niż 1.19.4 i Paperze starszym niż 1.12.2 oraz gdy ochrona DDoS zmienia zapytania.

## Ustawienia

`config.yml` ma opis przy każdej opcji. Na proxy liczą się tylko `one_reward_on_proxy`, `debug` i `dev`.

- Teksty przyjmują MiniMessage i kody `&a`. Pusty tekst (`""`) wyłącza wiadomość.
- `use_as_op: true` wykonuje komendy z konsoli. Gracz nie dostaje opa nawet na chwilę.
- `plugin_placeholders: true` dodaje `%spismc_votes%` (głosy z 30 dni), `%spismc_voted%` (tak albo nie)
  i `%spismc_next%` (czas do następnego głosu). Placeholdery innych pluginów działają wtedy
  w wiadomościach i komendach z nagrody. Przy `use_as_op: true` nie wstawiaj do nagród placeholderów,
  których treść ustala gracz (np. własny pseudonim), bo trafiłyby do komendy konsoli.
- `dev: true` łączy z `http://127.0.0.1:9000/api`. Gdy lokalne API ma inny port, wpisz cały adres,
  np. `dev: "http://127.0.0.1:8080/api"`.

## Jak pilnuje nagród

- Przed zapytaniem plugin zapisuje w `nagrody.txt` numer prośby. Gdy padnie sieć albo serwer, następna
  próba idzie z tym samym numerem i strona oddaje tę samą nagrodę.
- Numer znika z pliku tuż przed wykonaniem komend, więc nie wykonają się drugi raz.
- Przy proxy nick i nazwę serwera podaje proxy, a wiadomości na kanale `spismc:main` od graczy są odrzucane.
  Nie włączaj `proxy_mode`, gdy na proxy nie ma tego pluginu albo gracze mogą wejść na serwer z pominięciem proxy.

## Budowanie

Otwórz folder w IntelliJ, wybierz `Load Maven Project`, a potem w panelu Maven uruchom `package`.
Wynik to `target/SpisMC-1.0.0.jar`. Plik `original-...jar` nie ma bibliotek i nie zadziała.

- `core`: ustawienia, token, API i pilnowanie nagród, wspólne dla wszystkich silników
- `bukkit`, `bungee`, `velocity`: to, co jest inne w każdym silniku

Kod używa Javy 8 i API Spigota 1.8.8, a nowsze funkcje sprawdza dopiero w trakcie działania.
Nie dotyka wnętrza serwera (NMS), dlatego nowe wersje gry nie powinny go psuć.

## Nowa wersja na GitHubie

Każdy push uruchamia testy i buduje jar. Release powstaje dopiero po wysłaniu tagu:

1. Zmień `<version>` w `pom.xml`, zrób commit i push.
2. `git tag v1.2.0`, potem `git push origin v1.2.0` (tag musi się zgadzać z wersją w `pom.xml`).

Po chwili jar jest w zakładce Releases. To samo robi przycisk `Run workflow` w Actions.
