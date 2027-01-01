# SpisMC, plugin z nagrodami za głosy

Gracz głosuje na [spismc.pl](https://spismc.pl), wpisuje w grze `/spismc zaglosuj` i dostaje nagrodę.
Jeden plik jar działa na Paperze, Spigocie i Purpurze od 1.8.8, na Folii, Velocity, BungeeCordzie i Waterfallu.

## Instalacja

**Jeden serwer:** wrzuć `SpisMC-1.3.0.jar` do `plugins`, uruchom serwer i wpisz `/spismc token`.
Powstanie `plugins/SpisMC/token.txt`. Jego treść wklej na stronie przy dodawaniu serwera.

**Serwery za proxy:**

1. Wrzuć ten sam plik na proxy i na każdy serwer.
2. Na serwerach ustaw `proxy_mode: true`. Reszta ich `config.yml` przestaje działać.
3. Nagrody i teksty ustaw w `config.yml` na proxy: `plugins/spismc` (Velocity) albo `plugins/SpisMC` (BungeeCord).
4. Token powstaje przy starcie proxy, w pliku `token.txt` w tym samym folderze.
5. Wejdź raz przez proxy na każdy serwer jako operator. Serwer pozna wtedy proxy i zacznie wydawać nagrody.

Aktualizując, usuń z `plugins` stary plik jar. Na proxy i na wszystkich serwerach musi być ta sama wersja.
Po przejściu z 1.1.0 powtórz krok 5.

Token jest jak hasło. Kto go ma, może odbierać nagrody za głosy na Twój serwer.

## Komendy

| Komenda | Gdzie | Co robi |
| --- | --- | --- |
| `/spismc zaglosuj` | serwer | Sprawdza głos i wydaje nagrodę. Bez głosu podaje link do głosowania |
| `/spismc polacz` | serwer | Podaje graczowi premium kod do logowania na stronie. Działa 5 minut |
| `/spismc reload` | serwer | Wczytuje `config.yml` od nowa |
| `/spismc token` | serwer | Tworzy token, jeśli go nie ma, i podaje, w którym pliku jest |
| `/spismcproxy reload`, `/spismcproxy token` | proxy | To samo dla proxy |

Komendy administratora wymagają uprawnienia `spismc.admin`. Na serwerze mają je operatorzy.

`/spismc reload` na serwerze za proxy wczytuje ustawienia z proxy.

## Logowanie na stronie kodem z gry

Gracz wpisuje `/spismc polacz`, klika kod w wiadomości albo przepisuje go na spismc.pl.
Wiadomość widzi tylko ten gracz. Kodu nie ma w konsoli ani logach serwera i proxy, nawet przy `debug: true`.
Gra zapisuje jednak czat w logach na komputerze gracza, więc kod działa 5 minut i tylko raz.

Kod dostają tylko gracze premium. Plugin nie pyta o to gracza ani nie zgaduje po nicku, tylko sprawdza,
czy serwer potwierdził jego sesję w Mojangu:

- pojedynczy serwer: `online-mode=true` w `server.properties`,
- za proxy: Velocity i BungeeCord mówią to o każdym graczu osobno. Działa więc też na sieci, na którą
  wchodzą gracze premium i bez premium, jeśli plugin do logowania włącza graczom premium sprawdzanie sesji na proxy.

Pojedynczy serwer z `online-mode=false` nikogo nie potwierdzi, nawet z pluginem typu FastLogin.
Jego gracze premium muszą użyć komendy na innym serwerze.

Na proxy i na serwerach potrzebna jest wersja 1.3.0. Komenda działa dopiero po zatwierdzeniu serwera na stronie.

## Aktualny skin na profilu

Gdy gracz premium wchodzi do gry, plugin po 20 sekundach podaje stronie jego UUID, nick oraz skróty skina i peleryny.
Strona porównuje je z tym, co ma zapisane, i przy różnicy pobiera nowe dane z Mojanga.
Gracz bez profilu na spismc.pl niczego tam przez to nie zakłada. Nie trzeba nic ustawiać.

Za proxy robi to proxy. Tak jak przy kodzie, pojedynczy serwer musi mieć `online-mode=true`.

## Jak strona sprawdza serwer

Strona pinguje adres i w polu portu wpisuje losowe liczby. Plugin odsyła je do API razem z tokenem.
Nic nie pojawia się w MOTD, więc inne pluginy od MOTD nie przeszkadzają. Token musi już istnieć.
Ochrona DDoS, która sama odpowiada na pingi, może to zablokować.

## Ustawienia

`config.yml` ma opis przy każdej opcji. Za proxy liczy się tylko plik na proxy.

- Teksty przyjmują MiniMessage i kody `&a`. Pusty tekst (`""`) wyłącza wiadomość.
- Po aktualizacji z 1.0 lub 1.1 plugin raz podmienia w `config.yml` stare domyślne teksty na nowe.
  Tekstów, które ktoś zmienił, i reszty pliku nie rusza.
- `use_as_op: true` wykonuje komendy z konsoli. Gracz nie dostaje opa nawet na chwilę.
- `plugin_placeholders: true` dodaje `%spismc_votes%` (głosy z 30 dni), `%spismc_voted%` (tak albo nie)
  i `%spismc_next%` (czas do następnego głosu). Placeholdery innych pluginów działają wtedy
  w wiadomościach i komendach z nagrody. Przy `use_as_op: true` nie wstawiaj do nagród placeholderów,
  których treść ustala gracz (np. własny pseudonim), bo trafiłyby do komendy konsoli.
- `server_rewards` (tylko na proxy) daje wybranemu serwerowi inne nagrody niż `rewards`.
- `dev: true` łączy z `http://127.0.0.1:9000/api`. Gdy lokalne API ma inny port, wpisz cały adres,
  np. `dev: "http://127.0.0.1:8080/api"`.

## Jak pilnuje nagród

- Przed zapytaniem plugin zapisuje w `nagrody.txt` numer prośby. Gdy padnie sieć albo serwer, następna
  próba idzie z tym samym numerem i strona oddaje tę samą nagrodę.
- Numer znika z pliku tuż przed wykonaniem komend, więc nie wykonają się drugi raz.
- Przy proxy nick i nazwę serwera podaje proxy, a wiadomości od graczy są odrzucane.
- Odpowiedzi proxy są podpisane, żeby gracz nie mógł się pod nie podszyć i wykonać komend z konsoli.
  Serwer dostaje klucz do sprawdzania podpisu, gdy operator wejdzie przez proxy, i trzyma go w `klucz-proxy.txt`.
  Klucz wynika z tokenu, więc po zmianie tokenu operator musi wejść jeszcze raz.
- Serwery za proxy zabezpiecz tak, żeby nie dało się na nie wejść z pominięciem proxy.

## Budowanie

Otwórz folder w IntelliJ, wybierz `Load Maven Project`, a potem w panelu Maven uruchom `package`.
Wynik to `target/SpisMC-1.3.0.jar`. Plik `original-...jar` nie ma bibliotek i nie zadziała.

- `core`: ustawienia, token, API i pilnowanie nagród, wspólne dla wszystkich silników
- `bukkit`, `bungee`, `velocity`: to, co jest inne w każdym silniku

Kod używa Javy 8 i API Spigota 1.8.8, a nowsze funkcje sprawdza dopiero w trakcie działania.
Na nowych silnikach nie dotyka wnętrza serwera (NMS), dlatego nowe wersje gry nie powinny go psuć.
Wyjątek to `HandshakeReader` dla Spigota przed 1.19.4 i Papera przed 1.12.2, które już się nie zmienią.
