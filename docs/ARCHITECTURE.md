# Arquitetura e protocolo — ErikrafT Beam

## Por que HCE + Reader Mode

O Android Beam original (Android 4.0–9) usava NFC Peer-to-Peer (SNEP/NPP),
removido no Android 10+. Não há API pública equivalente. O ErikrafT Beam
implementa um protocolo próprio de aproximação:

- **Receptor**: `BeamHceService` (HostApduService, AID `F04552494B52414654`)
  publica o payload da sessão enquanto a tela Receber está aberta.
- **Remetente**: `NfcReader` ativa o Reader Mode, seleciona o AID via IsoDep
  e lê o payload por APDU, com GET RESPONSE (`00 C0`) para respostas > 250 B.
- Payload: `erikraft-beam://v1?mode=…&token=<64 hex>&name=…&port=47821&exp=…&tr=…`
  — o mesmo formato do QR Code do Universal Beam.

## Protocolo de transferência (v1)

Sobre qualquer stream confiável (RFCOMM ou socket TCP do Wi-Fi Direct):

- Quadros `[4 B tamanho][nonce 12 B + AES-256-GCM(tipo + payload)]`,
  tamanho validado (máx. 1 MiB), blocos de dados de 64 KiB.
- Chave: HKDF-HMAC-SHA256(token da sessão). Handshake `HELLO` com prova HMAC.
- `MANIFEST` (nome, tamanho, MIME, SHA-256 por arquivo) → confirmação
  explícita do destinatário → `ACCEPT` com offsets de retomada ou `REJECT`.
- `FILE_START`/`DATA`/`FILE_END` por arquivo; receptor grava `.part`,
  confere SHA-256 e só então publica em `Downloads/ErikrafT Beam`.
- `DONE` nos dois sentidos após a verificação de integridade.

### TLS x AES-GCM

O requisito original pedia TLS. `SSLSocket` não existe sobre RFCOMM, e
certificados autoassinados exigiriam fixação de impressão digital trocada
por NFC/QR nos dois transportes. A escolha foi um único canal autenticado
AES-256-GCM com chave derivada do token temporário de uso único: mesma
confidencialidade e integridade, sem PKI improvisada, e idêntico em
Bluetooth e Wi-Fi Direct. Se um dia o transporte for só TCP, TLS com
pinning do certificado no payload da sessão é o caminho.

## Seleção de transporte

Prioridade automática: NFC+Wi-Fi Direct → NFC+Bluetooth → QR+Wi-Fi Direct →
QR+Bluetooth, sempre a partir das capacidades detectadas nos dois aparelhos
(NFC/HCE, Bluetooth ligado, Wi-Fi Direct da ROM, permissões). Seleção manual
disponível no Universal Beam; os dois lados precisam do mesmo transporte,
que viaja no payload da sessão.

## Wi-Fi Direct

O receptor cria o grupo (`createGroup`); o remetente descobre e conecta
(`groupOwnerIntent=0`). Quem for dono do grupo aceita o socket na porta da
sessão; o outro conecta no endereço do dono, com retentativas. Se a ROM
recusar grupo autônomo, o receptor aguarda o remetente formar o grupo.

## Estrutura

Módulo único com pacotes `core/`, `transport/`, `data/`, `ui/` e
`feature/transfer/` — a modularização pedida, sem o custo de build de
múltiplos módulos Gradle para um app deste tamanho. Os pacotes não dependem
da UI; o motor de transferência é testável em JVM pura (loopback).
