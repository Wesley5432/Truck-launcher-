#!/usr/bin/env bash
# Junta a raiz Linux com Wine, DXVK e PRoot e gera o pacote .tar.xz do TruckLauncher.
# Uso: assemble.sh <imagem-docker> <saida.tar.xz>
set -euo pipefail
IMAGE=$1; OUT=$2
WORK=$(mktemp -d); FS=$WORK/imagefs; mkdir -p "$FS"

echo "== Raiz Linux"
CID=$(docker create "$IMAGE")
docker export "$CID" | sudo tar -x -C "$FS" --exclude='./dev/*' --exclude='dev/*' --exclude='proc/*' --exclude='sys/*'
docker rm "$CID" >/dev/null
sudo chown -R "$(id -u):$(id -g)" "$FS"

echo "== Wine ($WINE_URL)"
mkdir -p "$FS/opt/wine"
curl -fsSL "$WINE_URL" | tar -xJ -C "$FS/opt/wine" --strip-components=1
[ -e "$FS/opt/wine/bin/wine64" ] || ln -s wine "$FS/opt/wine/bin/wine64"

echo "== DXVK ($DXVK_URL)"
mkdir -p "$FS/opt/dxvk"
curl -fsSL "$DXVK_URL" | tar -xz -C "$FS/opt/dxvk" --strip-components=1

echo "== PRoot (pacotes do Termux)"
TERMUX=https://packages-cf.termux.dev/apt/termux-main
curl -fsSL "$TERMUX/dists/stable/main/binary-aarch64/Packages" > "$WORK/Packages"
deb_path() { awk -v p="$1" '$1=="Package:"{cur=$2} $1=="Filename:" && cur==p {print $2; exit}' "$WORK/Packages"; }
mkdir -p "$WORK/termux" "$FS/android"
for pkg in proot libtalloc libandroid-shmem; do
  f=$(deb_path $pkg); echo "  $f"
  curl -fsSL "$TERMUX/$f" -o "$WORK/$pkg.deb"
  (cd "$WORK/termux" && ar x "../$pkg.deb" && tar -xf data.tar.* && rm -f data.tar.* control.tar.* debian-binary)
done
T=$WORK/termux/data/data/com.termux/files/usr
cp -L "$T/bin/proot" "$FS/android/proot"
cp -L "$T/libexec/proot/loader" "$FS/android/loader"
cp -L "$T"/lib/libtalloc.so.2 "$FS/android/libtalloc.so.2"
cp -L "$T"/lib/libandroid-shmem.so "$FS/android/libandroid-shmem.so"
# Toda biblioteca que o PRoot pede precisa estar no pacote ou no próprio Android.
for lib in $(readelf -d "$FS/android/proot" "$FS/android"/*.so | awk '/NEEDED/{print $5}' | tr -d '[]' | sort -u); do
  case $lib in libc.so|libdl.so|libm.so|liblog.so) ;;
    *) [ -e "$FS/android/$lib" ] || { echo "  FALTA biblioteca do PRoot: $lib"; exit 1; } ;;
  esac
done
chmod 755 "$FS/android/proot" "$FS/android/loader"

echo "== Verificação"
for f in android/proot android/loader usr/bin/box64 usr/bin/Xvfb opt/wine/bin/wine64 \
         opt/wine/bin/wineserver opt/dxvk/x64/d3d11.dll opt/dxvk/x64/dxgi.dll \
         usr/share/vulkan/icd.d/freedreno_icd.aarch64.json; do
  [ -e "$FS/$f" ] && echo "  ok  $f" || { echo "  FALTA $f"; exit 1; }
done
echo "  bibliotecas do proot: $(readelf -d "$FS/android/proot" | awk '/NEEDED/{print $5}' | tr -d '[]' | xargs)"
cat > "$FS/etc/trucklauncher/versions.txt" <<V
box64=$BOX64_REF
mesa=$MESA_REF
wine=$(basename "$WINE_URL")
dxvk=$(basename "$DXVK_URL")
proot=$(deb_path proot)
V
du -sh "$FS"

echo "== Compactando"
tar -C "$FS" --owner=0 --group=0 --hard-dereference -cf - . | xz -T0 -6 > "$OUT"
ls -lh "$OUT"
