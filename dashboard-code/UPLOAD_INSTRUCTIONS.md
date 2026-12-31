# Dashboard source upload instructions

The canonical dashboard source is app/src/main/assets/index.html. dashboard-code/index.html is kept in sync and checked by automated tests.

Preserve the existing compact BOT B / black-and-gold layout. Do not replace it with a new dashboard or add unrelated panels. Review any proposed dashboard change against the current Android bridge contract and the UI tests.

Do not include passwords, Gemini API keys, broker credentials, access tokens, refresh tokens or other secrets in dashboard source, screenshots or commits. The Gemini key is entered by the owner in the Android app and encrypted with Android Keystore.

The dashboard is a control/status interface. It does not directly connect to MT5 internals, read hidden chart data or prove that an order was executed. Runtime status and visible MT5 confirmation must come from the Android services.
