# Testes — ErikrafT Beam

## Automatizados (`:app:testDebugUnitTest`)

- Sessão: round-trip do payload NFC/QR, expiração, payload inválido.
- Criptografia: round-trip AES-GCM e detecção de adulteração.
- Nome de arquivo: sanitização contra path traversal.
- Transferência completa em loopback (arquivo pequeno + ~2,5 MB) com
  conferência SHA-256.
- Recusa pelo destinatário propaga para o remetente.
- Token errado falha no handshake.
- Retomada a partir de parcial de 120 KB.

Instrumentado (`:app:connectedAndroidTest`): pacote e detecção de
capacidades sem presumir NFC.

## Manuais necessários (hardware físico)

1. **Universal + Bluetooth** entre dois aparelhos (incl. Redmi 9C sem NFC).
2. **Universal + Wi-Fi Direct** — confirmar suporte da ROM do Redmi 9C
   (LineageOS Android 13) a descoberta/grupo; registrar o resultado aqui.
3. **Android Beam (NFC+Bluetooth)** entre dois aparelhos com NFC/HCE.
4. **S Beam (NFC+Wi-Fi Direct)** entre dois aparelhos com NFC/HCE.
5. Arquivo grande (> 500 MB), cancelamento no meio, retomada após queda,
   permissões negadas, Bluetooth/Wi-Fi desligados, sessão expirada.
