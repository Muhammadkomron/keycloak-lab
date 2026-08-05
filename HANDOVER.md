# Контекст для новой сессии

Скопируй всё ниже в новую сессию.

---

Продолжаем работу над входом по лицу и по SMS в Keycloak. Ниже — состояние дел,
чтобы не переоткрывать заново то, что уже выяснено.

## Репозитории

- `/Users/fwwtno1/PycharmProjects/keycloak-lab` — исходники провайдеров, ветка
  `feature/sms-otp-authenticator`, **ничего не закоммичено**
- `/Users/fwwtno1/PycharmProjects/keycloak` — ansible-деплой дев-сервера, тоже с
  незакоммиченными правками. Ключ `ansible/files/keycloak_vps_ed25519`,
  пароль vault в `ansible/.vault_pass` (оба на месте, gitignored)

## Что сделано

**`services/tface-authenticator`** — Keycloak SPI, вход по лицу. Страница снимает кадр
с камеры, шлёт в TFace, по возвращённому ПИНФЛ находит пользователя.

**`services/sms-otp-authenticator`** — вход по телефону с OTP. Добавлена проверка кода
оператора: `PhoneNumbers.java`, по умолчанию Uzmobile `77,95,99`.

**Тема `tface`** — оформление скопировано с `auth-gate.uztelecom.uz`: тёмный фон,
логотип, шрифт Manrope, овальная рамка камеры.

У обоих модулей есть самопроверки, запускаются без сборки:

```
java services/tface-authenticator/src/main/java/uz/uzcloud/keycloak/tface/TfacePolicy.java
java services/sms-otp-authenticator/src/main/java/uz/uzcloud/keycloak/smsauth/PhoneNumbers.java
```

## Контракт TFace — выяснен опытным путём, спецификации нет

```
POST https://tface.utc.uz/verify
Basic auth, Content-Type: application/json
{"image": "<base64 JPEG>"}
```

- **multipart не работает** — сервис отдаёт 500 с пустым телом при любом имени поля
- поле называется **`image`**; при любом другом имени приходит 400 `"No face data detected."`
- ответ отдаёт ПИНФЛ под ключом **`inn`** (14 цифр — это ПИНФЛ, не ИНН). У нас атрибут
  пользователя называется `pinfl`, ключ сервиса менять нельзя
- **качество кадра влияет на антиспуфинг**: одно лицо, 640px/0.80 → deepfake 0.71,
  720px/0.85 → 0.99. Больше нельзя — поле формы упрётся в лимит Keycloak ~128 КБ (413)

## Сеть

| Откуда | TFace | SMS-шлюз |
|---|---|---|
| Mac разработчика | работает (401 без логина, 200 с логином) | работает |
| дев-сервер `89.126.211.36` | **403, нужен белый список** | работает |

`172.17.6.127` с дев-сервера недостижим: у него нет маршрута в ту сеть, плюс адрес
пересекается с подсетью Docker `172.17.0.0/16`. Запись в hosts не помогает — она не
создаёт канал. Нужно попросить владельцев TFace добавить `89.126.211.36` в белый список.

Пока доступа нет, на дев-сервере вместо TFace работает заглушка — контейнер `tface-mock`
в сети `keycloak-stack_internal`, отдаёт константный ПИНФЛ. Поэтому там **любое лицо
входит как один и тот же пользователь**, это не баг.

## Что проверено

- **боевой TFace, локально**: реальное лицо → similarity 0.9999, liveness 0.99,
  deepfake 0.98 → вход в свою учётку
- **дев-сервер**: вход по лицу через заглушку, вход по SMS, отсечка чужих операторов
- **Nextcloud SAML** — вся цепочка nc-dev → Keycloak → лицо → возврат в Nextcloud

## Инфраструктура

- локально: `docker compose up -d` в keycloak-lab, Keycloak на :8180, Nextcloud на :8081
- дев-сервер: `cd ~/PycharmProjects/keycloak/ansible && ansible-playbook site.yml
  --start-at-task="Create stack directory tree"` — простой около 40 секунд.
  Роли `base` и `docker` пропускаем: на сервере сломан `apt update` из-за мёртвого
  репозитория Ookla speedtest, из-за этого же не ставятся security-обновления
- дев-Keycloak `https://keycloak.dev.uzinfra.uz`, реалма `face-test-2`, флоу
  `sms-or-face-browser` (лицо ИЛИ телефон), пользователь `faceuser`

## Открытые вопросы

1. **Белый список для TFace** — главный блокер настоящего распознавания на сервере
2. **nc-dev, моя ошибка**: удалён провайдер `user_saml` «Telecom Cloud SSO»
   (указывал на `https://auth.uzcloud.uz/realms/telecom-cloud`, подписывал запросы,
   приватный ключ SP утерян). Рабочий вход через `user_oidc` **не задет**.
   Админ будет настраивать hub и Keycloak заново — **ничего там не трогать**
3. **`user_saml` перехватил `/login`** на nc-dev: обычная форма доступна только через
   `/login?direct=1`. Лечится переключателем «Use normal Nextcloud login form»
4. **Ничего не закоммичено** в обоих репозиториях
5. Мелочи: реалма `face-test` мертва, учётка `faceuser` на nc-dev от теста

## Как я работаю

Отвечай по-русски. Не трогай прод-системы без явного разрешения. Секреты не бери в
команды напрямую — они лежат в `.env` и в ansible-vault.
