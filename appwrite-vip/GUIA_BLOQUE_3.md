# Bloque 3: Appwrite Function `verify-vip-webhook` (Verificación Segura)

Este bloque recibe la notificación automática (webhook) de **PayerURL** cuando el usuario completa el pago en **USDT BEP-20** y activa `esVIP = true` únicamente después de validar la firma criptográfica HMAC-SHA256.

## Archivos creados
- `functions/verify-vip-webhook/package.json`
- `functions/verify-vip-webhook/src/verifySignature.js`
- `functions/verify-vip-webhook/src/main.js`
- `functions/verify-vip-webhook/.env.example`
- `functions/verify-vip-webhook/test/webhook.test.js`
- Actualizado `appwrite.config.json` con la función `verify-vip-webhook`.

## Reglas clave implementadas
1. **Siempre HTTP 200**: PayerURL interpreta cualquier respuesta `400`/`500` como fallo de entrega y reintenta indefinidamente. Por eso siempre devolvemos HTTP `200` con el estado real dentro del JSON:
   - `{"status": 2040}`: firma válida y VIP activado.
   - `{"status": 2030}`: firma o llave pública inválida (NO se activa el VIP).
   - `{"status": 2050}`: falta algún dato o pago incompleto.
   - `{"status": 20000}`: pago cancelado.
2. **Idempotencia**: si PayerURL envía el mismo webhook dos veces para una orden ya marcada como `paid`, responde `{"status": 2040}` sin repetir cambios.
3. **Permiso `execute: ["any"]`**: obligatorio solo en esta función porque PayerURL la llama desde internet, pero protegida con HMAC-SHA256 usando `PAYERURL_SECRET_KEY`.
