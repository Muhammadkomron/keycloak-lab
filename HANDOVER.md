# Контекст для новой сессии

Скопируй всё ниже в новую сессию.

---

Продолжаем работу над входом по лицу (TFace) и по SMS в Keycloak.

## Задача на эту сессию

Подключить **дев-Keycloak к nc-dev по OIDC**, чтобы на экране входа `nc-dev.uzcloud.uz`
было две кнопки:

```
Login with Telecom Cloud SSO   ← уже есть, прод-Keycloak auth.uzcloud.uz
Login with Dev SSO             ← добавить, дев-Keycloak, реалма face-test-2
```

Через вторую должны работать вход по лицу и по SMS.

**SAML не использовать.** Приложение `user_saml` на nc-dev выключено — так и оставить.
Прошлая попытка через SAML привела к поломкам, разбор в конце файла.

## Что уже сделано и работает

**`services/tface-authenticator`** — Keycloak SPI, вход по лицу: страница снимает кадр,
шлёт в TFace, по возвращённому ПИНФЛ находит пользователя.

**`services/sms-otp-authenticator`** — вход по телефону с OTP, плюс проверка кода
оператора (`PhoneNumbers.java`, Uzmobile `77,95,99`).

**Тема `tface`** — оформление скопировано с `auth-gate.uztelecom.uz`.

Самопроверки, работают без сборки:

```
java services/tface-authenticator/src/main/java/uz/uzcloud/keycloak/tface/TfacePolicy.java
java services/sms-otp-authenticator/src/main/java/uz/uzcloud/keycloak/smsauth/PhoneNumbers.java
```

## Репозитории

- `/Users/fwwtno1/PycharmProjects/keycloak-lab` — исходники, ветка
  `feature/sms-otp-authenticator`, **ничего не закоммичено**
- `/Users/fwwtno1/PycharmProjects/keycloak` — ansible-деплой, тоже с незакоммиченными
  правками. Ключ `ansible/files/keycloak_vps_ed25519`, пароль vault в `ansible/.vault_pass`

## Дев-Keycloak

```
https://keycloak.dev.uzinfra.uz   реалма face-test-2
флоу sms-or-face-browser          лицо ИЛИ телефон, выбор через «Try Another Way»
пользователь faceuser             pinfl 50905016450010, phoneNumber 998998705191
клиент nextcloud                  OIDC, секрет во вкладке Credentials
```

У клиента `nextcloud` в redirect URIs сейчас только localhost — для nc-dev надо
добавить `https://nc-dev.uzcloud.uz/apps/user_oidc/code`.

Команда для регистрации провайдера на стороне Nextcloud (секрет взять из админки):

```
occ user_oidc:provider "Dev SSO" --clientid=nextcloud --clientsecret=<секрет> \
  --discoveryuri=https://keycloak.dev.uzinfra.uz/realms/face-test-2/.well-known/openid-configuration \
  --mapping-uid=preferred_username --mapping-email=email --mapping-display-name=name \
  --scope="openid email profile"
```

Локально этот способ уже проверен и работал.

## Контракт TFace — выяснен опытом, спецификации нет

```
POST https://tface.utc.uz/verify
Basic auth, Content-Type: application/json
{"image": "<base64 JPEG>"}
```

- **multipart не работает** — 500 с пустым телом при любом имени поля
- поле называется **`image`**; при другом имени приходит 400 `"No face data detected."`
- ПИНФЛ возвращается под ключом **`inn`** (14 цифр). Наш атрибут пользователя — `pinfl`
- **качество кадра влияет на антиспуфинг**: 640px/0.80 → deepfake 0.71,
  720px/0.85 → 0.99. Выше нельзя — поле формы упрётся в лимит Keycloak ~128 КБ (413)

## Сеть

| Откуда | TFace | SMS-шлюз |
|---|---|---|
| Mac разработчика | работает | работает |
| дев-сервер `89.126.211.36` | **403, нужен белый список** | работает |

`172.17.6.127` с дев-сервера недостижим: нет маршрута, плюс адрес пересекается с
подсетью Docker `172.17.0.0/16`. Запись в hosts не помогает — она не создаёт канал.

Заглушки больше нет — снесена вместе с контейнером `tface-mock`. Пока IP не в белом
списке, вход по лицу на дев-сервере не работает вовсе: TFace отвечает `403 Access
Denied` одинаково с учёткой и без неё, то есть режет фильтр по адресу, а не авторизация.

## Что проверено

- **боевой TFace, локально с Mac**: реальное лицо → similarity 0.9999, liveness 0.99,
  deepfake 0.98 → вход в свою учётку
- **локально, настоящее лицо через боевой TFace**: similarity 0.9999, liveness 0.99,
  deepfake 0.98 → в id_token приходит именно тот пользователь, чей ПИНФЛ вернул сервис
- **дев-сервер**: отсечка чужих операторов у SMS
- **OIDC-связка Nextcloud → дев-Keycloak** — проверена локально, полный круг

## Инфраструктура

- локально: `docker compose up -d` в keycloak-lab, Keycloak :8180, Nextcloud :8081
- дев-сервер: `cd ~/PycharmProjects/keycloak/ansible && ansible-playbook site.yml
  --start-at-task="Create stack directory tree"` — простой около 40 секунд.
  Роли `base` и `docker` пропускаем: на сервере сломан `apt update` из-за мёртвого
  репозитория Ookla speedtest, из-за него же не ставятся security-обновления

## Осторожно

- **`hub.uzcloud.uz` — прод, не трогать.** Он работает по SAML, `/login` там штатно
  редиректит на экран выбора
- **nc-dev — общий стенд.** Перед включением/выключением приложений спрашивать:
  прошлый раз включение `user_saml` перехватило `/login` и спрятало рабочую кнопку
- аварийный вход в nc-dev: `/login?direct=1`

## Открытые вопросы

1. **Белый список для `89.126.211.36`** — главный блокер настоящего распознавания на сервере
2. **Ничего не закоммичено** в обоих репозиториях
3. Мелочи: реалма `face-test` мертва, учётка `faceuser` на nc-dev от теста

## Как я работаю

Отвечай по-русски. Прод не трогать. Секреты не подставлять в команды напрямую — они
в `.env` и в ansible-vault.
