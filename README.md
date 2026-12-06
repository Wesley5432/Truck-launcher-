# TruckLauncher

App Android para rodar a **sua cópia de PC** do Euro Truck Simulator 2 no celular,
feito para Snapdragon 8 Elite (POCO F7 Ultra, 16 GB). Não vem com o jogo:
você copia a pasta do jogo que já comprou.

## Como compilar (sem PC)
1. Crie um repositório no GitHub e envie esta pasta.
2. Vá em **Actions → Compilar APK** e espere terminar (~5 min).
3. Baixe o artefato `TruckLauncher-apk`, extraia e instale o `.apk` no celular.

Com PC: abra a pasta no Android Studio e use *Run*.

## Como funciona
```
eurotrucks2.exe (x86-64, Windows)
  └─ Wine    → API do Windows
  └─ Box64   → traduz x86-64 para ARM64
  └─ DXVK    → DirectX 11 → Vulkan
  └─ Turnip  → driver Vulkan aberto para Adreno 830
  └─ TruckLauncher → telas, controles, volante, ajustes (este código)
```

## Plano
| Fase | O que é | Situação |
|---|---|---|
| 1 | App, verificação do aparelho, pasta do jogo, config.cfg leve, controles na tela, volante por inclinação, envio do controle por UDP | **Pronto** |
| 1.5 | Tela "Configurações do jogo" (resolução, escala 3D, FPS, modo Box64, núcleos, contador de FPS) e perfis por processador | **Pronto** |
| 2A | Instalador do ambiente Windows (.tar.xz com Box64, Wine, DXVK, Turnip), comando de execução com glibc e núcleos rápidos | **Pronto** |
| 2B | Servidor X11 que desenha numa Surface do Android, para o jogo aparecer na tela | A fazer |
| 3 | `xinput1_3.dll` que recebe o UDP (porta 7941) e mostra um controle de Xbox ao jogo | A fazer |
| 4 | Steam dentro do Wine (o jogo da Steam exige o cliente aberto) | A fazer |

Protocolo do controle (UDP 127.0.0.1:7941, 20 bytes, little-endian):
`"TLC1"` | volante f32 (−1..1) | acelerador f32 | freio f32 | botões u32

## Pacote do ambiente Windows (fase 2A)
Um único `.tar.xz` cuja raiz contém:
```
usr/bin/box64
usr/lib/ld-linux-aarch64.so.1   (+ bibliotecas glibc ARM64)
opt/wine/bin/wine64             (+ opt/wine/lib/wine)
opt/dxvk/x64/d3d11.dll, dxgi.dll
usr/share/vulkan/icd.d/freedreno_icd.aarch64.json (+ libvulkan_freedreno.so)
```
Instale pelo botão **Instalar ambiente Windows** na tela inicial.

## Observações
- `targetSdk 28` de propósito: versões novas do Android proíbem executar binários
  salvos pelo próprio app. Por isso o app é instalado manualmente, fora da Play Store.
- Não use nome nem logo do jogo ao publicar o app (marcas da SCS Software).
- Box64, Wine, DXVK e Mesa/Turnip são open source; mantenha as licenças e os créditos deles.
