# ErikrafT Beam

Aplicativo Android nativo que recupera a experiência clássica de compartilhamento
por aproximação do **Android Beam** (Ice Cream Sandwich / Jelly Bean) e do
**Samsung S Beam** (TouchWiz — Galaxy S III, S4 e Note II), usando tecnologia
compatível com Androids modernos.

> Os logos são referências visuais às tecnologias originais, reutilizados dos
> projetos do autor (`Drop-Android` e `ErikrafT-Multi-tool-App`). Este não é um
> aplicativo oficial do Google nem da Samsung. Não existe um logo independente
> do Samsung S Beam nos projetos do autor, por isso o modo S Beam usa o logo
> da Samsung, sem alteração.

## Modalidades

| Modalidade | Identidade | Como funciona |
|---|---|---|
| **Android Beam** | logo Android Beam (`ic_android_beam.xml`, do Drop-Android) | NFC (HCE + Reader Mode) troca o token da sessão; **Bluetooth Classic RFCOMM** transfere |
| **Samsung S Beam** | logo Samsung (`logo_samsung.png`, do ErikrafT-Multi-tool-App) | NFC troca o token da sessão; **Wi-Fi Direct** transfere em alta velocidade |
| **Universal Beam** | QR Code | Sem NFC: QR Code (ou link de sessão) + **Wi-Fi Direct** ou **Bluetooth** |

O Android Beam original usava NFC Peer-to-Peer, removido das versões modernas
do Android. O ErikrafT Beam **não** tenta restaurar APIs inexistentes: quem
recebe emula um cartão via **Host-based Card Emulation (HCE)** e quem envia lê
o payload da sessão com **NFC Reader Mode** (APDU/IsoDep). Sem NFC ou sem HCE,
o Universal Beam cobre o aparelho — por exemplo o **Xiaomi Redmi 9C
(M2006C3MG) com LineageOS Android 13, que não tem NFC**.

## Recursos

- Kotlin + Jetpack Compose, visual clássico azul/ciano estilo ICS/TouchWiz
  (gradientes, brilho, ondas NFC animadas, “Toque para compartilhar”).
- Seleção de arquivos pelo Storage Access Framework, qualquer formato
  (JPG, PNG, WebP, MP4, MKV, MP3, FLAC, PDF, DOCX, APK, ZIP…), inclusive pelo
  menu **Compartilhar** de outros apps.
- Transferência em stream (blocos de 64 KiB, nunca o arquivo inteiro na
  memória), progresso, velocidade em MB/s, tempo estimado e cancelamento.
- **Retomada**: se a conexão cair, o receptor guarda o parcial e informa o
  offset; o remetente continua de onde parou.
- Histórico (Room) e configurações (DataStore), tudo local.
- Sem root, sem conta, sem Firebase, sem servidor e **sem internet** para
  transferências locais.

## Segurança

- Token aleatório de 32 bytes, **uso único**, expira em 5 minutos, trocado só
  por NFC/QR/link de sessão. O QR/NFC não expõe dados pessoais.
- Chave da sessão derivada com **HKDF-HMAC-SHA256**; todos os quadros são
  cifrados e autenticados com **AES-256-GCM** (criptografia padrão da
  plataforma, nenhum algoritmo próprio). O handshake prova posse do token
  com HMAC em tempo constante.
- O destinatário **sempre confirma** antes de receber (configurável), e cada
  arquivo só é salvo em `Downloads/ErikrafT Beam` depois que o **SHA-256**
  confere com o manifesto.
- Nota sobre TLS: sockets TCP do Wi-Fi Direct poderiam usar TLS, mas o
  RFCOMM do Bluetooth não expõe `SSLSocket`; para um protocolo único e
  auditável nos dois transportes, a confidencialidade/autenticação é feita
  com AES-256-GCM autenticado sobre o token de sessão, em vez de certificados
  autoassinados. Ver `docs/ARCHITECTURE.md`.

## Como usar

1. Nos dois aparelhos, abra o ErikrafT Beam e escolha a mesma modalidade.
2. Quem **recebe** toca em “Receber arquivos” e mantém a tela aberta
   (NFC: encoste os aparelhos; Universal: mostre o QR Code).
3. Quem **envia** seleciona os arquivos, encosta no outro aparelho ou
   escaneia o QR Code, escolhe o destinatário na lista e aguarda a confirmação.
4. No Universal Beam, os dois precisam escolher o mesmo transporte
   (Wi-Fi Direct ou Bluetooth). Sem câmera, cole o link `erikraft-beam://…`
   exibido no outro aparelho.

## Permissões

NFC; Bluetooth (`BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` no Android 12+; clássicas
até o Android 11); Wi-Fi Direct (`NEARBY_WIFI_DEVICES` no Android 13+;
localização até o Android 12, exigência da API de descoberta); câmera apenas
para ler QR Code; notificações para o serviço em primeiro plano durante a
transferência. Nenhuma capacidade é declarada obrigatória no manifesto —
aparelhos sem NFC/Bluetooth/Wi-Fi Direct instalam e usam o que tiverem.

## Compatibilidade

- `minSdk 23` (Android 6.0), `targetSdk 35`, `compileSdk 35`.
- A compatibilidade é detectada em tempo de execução (NFC, HCE, Bluetooth,
  Wi-Fi Direct, câmera) e mostrada na tela inicial; nenhuma tecnologia é
  apresentada como disponível sem verificação.
- Wi-Fi Direct depende da ROM: em algumas ROMs customizadas a criação de
  grupo autônomo é recusada; nesse caso o app aguarda o remetente formar o
  grupo ao conectar e informa o erro se a descoberta falhar.

## Como compilar

Requer JDK 17 e Android SDK (platform 35, build-tools 35).

```bash
./gradlew :app:testDebugUnitTest   # testes unitários do protocolo
./gradlew :app:assembleDebug       # APK debug instalável
./gradlew :app:bundleRelease       # AAB para publicação (assine com sua chave)
```

O APK debug fica em `app/build/outputs/apk/debug/` e o AAB em
`app/build/outputs/bundle/release/`. Nenhuma chave privada fica no repositório.
O GitHub Actions (`.github/workflows/android.yml`) compila, testa e publica
APK/AAB como artefato a cada push.

## Arquitetura

Módulo único `app` com pacotes modulares (ver `docs/ARCHITECTURE.md`):

```
core/model        modos, transportes, capacidades, progresso
core/session      payload de sessão (NFC/QR), expiração, código de pareamento
core/security     HKDF, AES-256-GCM, HMAC, SHA-256
core/protocol     quadros cifrados sobre qualquer stream
core/storage      motor de transferência (stream, retomada, integridade), SAF/Downloads
transport/nfc     HCE (HostApduService) + Reader Mode (IsoDep/APDU)
transport/bluetooth  Bluetooth Classic RFCOMM + descoberta
transport/wifidirect WifiP2pManager, grupo, socket TCP
transport/qr      geração de QR (ZXing); leitura com CameraX + ML Kit
data              Room (histórico) + DataStore (configurações)
ui                Jetpack Compose, tema clássico ICS/TouchWiz
feature/transfer  serviço em primeiro plano durante a transferência
```

## Limitações conhecidas

- NFC/HCE, Bluetooth e Wi-Fi Direct só podem ser validados de verdade em
  hardware físico; os testes automatizados cobrem protocolo, criptografia,
  sessão, transferência completa em loopback, recusa, token errado e retomada.
- A velocidade do modo Bluetooth é a do RFCOMM (bem menor que Wi-Fi Direct).
- Os dois aparelhos precisam ter o ErikrafT Beam instalado; não há
  interoperabilidade com o Android Beam/S Beam originais (APIs removidas).
