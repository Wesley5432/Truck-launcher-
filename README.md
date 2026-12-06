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
| 2B | Tela do jogo: Xvfb (tela virtual) → arquivo mapeado → textura na GPU; toque/botões → X11 (XTEST); controles viram teclas padrão do jogo | **Pronto (sem teste no celular)** |
| 3 | `xinput1_3.dll` que recebe o UDP (porta 7941) e mostra um controle de Xbox ao jogo | A fazer |
| 4 | Steam dentro do Wine (o jogo da Steam exige o cliente aberto) | A fazer |

Protocolo do controle (UDP 127.0.0.1:7941, 20 bytes, little-endian):
`"TLC1"` | volante f32 (−1..1) | acelerador f32 | freio f32 | botões u32

## Pacote do ambiente Windows (fase 2A)
Um único `.tar.xz` com um Linux ARM64 (glibc) cuja raiz contém:
```
android/proot, android/loader   (PRoot compilado para Android + bibliotecas dele)
usr/bin/Xvfb                    (+ xkbcomp e /usr/share/X11/xkb)
usr/bin/box64
usr/lib/ld-linux-aarch64.so.1   (+ bibliotecas glibc ARM64)
opt/wine/bin/wine64             (+ opt/wine/lib/wine)
opt/dxvk/x64/d3d11.dll, dxgi.dll
usr/share/vulkan/icd.d/freedreno_icd.aarch64.json (+ libvulkan_freedreno.so)
```
Instale pelo botão **Instalar ambiente Windows** na tela inicial.

## Como a imagem chega à tela (fase 2B)
```
Jogo (DirectX 11) → DXVK → Turnip (Vulkan, GPU) → cópia do quadro → Xvfb (tela virtual)
Xvfb -fbdir → arquivo mapeado na memória → app envia como textura → GPU desenha na tela
Toque / botões → cliente X11 próprio (extensão XTEST) → mouse e teclado no jogo
```
Essa primeira versão copia cada quadro pela CPU (MESA_VK_WSI_DEBUG=sw). Funciona, mas
custa desempenho; trocar por buffers compartilhados da GPU é uma otimização da fase 3.

Até a fase 3, os controles viram as teclas padrão do jogo (W/S/A/D, Shift/Ctrl para
marchas, [ ] para piscas, H buzina, L farol, E motor, Espaço freio de mão, Esc menu).
Volante e pedais analógicos são simulados apertando a tecla em pulsos de 50 ms.

## Observações
- `targetSdk 28` de propósito: versões novas do Android proíbem executar binários
  salvos pelo próprio app. Por isso o app é instalado manualmente, fora da Play Store.
- Não use nome nem logo do jogo ao publicar o app (marcas da SCS Software).
- Box64, Wine, DXVK e Mesa/Turnip são open source; mantenha as licenças e os créditos deles.
