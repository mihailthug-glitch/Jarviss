# Kumar Live Update: контракт `GET /jarvis/config`

Приложение запрашивает конфигурацию по HTTPS каждые 30 минут. Запрос публичный и не требует токена.
Если endpoint недоступен, payload некорректен или сеть отсутствует, приложение продолжает работать на последней проверенной конфигурации и встроенных значениях.

Пример ответа (schema 1):

```json
{
  "schema": 1,
  "revision": 12,
  "theme": { "background": "#09090D", "surface": "#111116", "card": "#17131B", "primary": "#B5122B", "accent": "#FF354F", "divider": "#29232D" },
  "features": { "text_commands": true, "new_profile": true, "kumar_chat": true },
  "branding": { "app_name": "Kumar", "welcome": "Добро пожаловать" },
  "limits": { "max_gallery_items": 24 },
  "resources": { "profile_placeholder": "https://cdn.example.com/profile-placeholder.webp" }
}
```

## Поддерживаемые поля

- `theme`: безопасные HEX-цвета. Слишком светлые поверхности и нечитаемые акценты отклоняются.
- `features`: feature flags. Неизвестные флаги не включают новые функции сами по себе.
- `branding`: удалённые короткие строки интерфейса через `RemoteConfig.text()`.
- `limits`: числовые параметры через `RemoteConfig.number()`, всегда с локальным диапазоном.
- `resources`: ссылки на статические ресурсы через `RemoteConfig.assetUrl()`. Принимаются только HTTPS URL без userinfo и fragment.

Максимальный размер ответа 64 КБ. `schema` должен быть равен 1. Конфигурация полностью считается недоверенными данными: приложение не загружает и не исполняет DEX, JAR, SO, JavaScript, Kotlin или другие скрипты. URL ресурсов не является командой на выполнение.

Remote config не может менять Android Manifest, разрешения, подпись, нативные компоненты или код APK. Такие изменения требуют новой сборки. Профили, переписки, покупки и настройки аккаунта остаются на сервере и не должны перезаписываться удалённой конфигурацией.