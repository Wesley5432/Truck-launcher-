# Linux ARM64 (glibc) usado pelo TruckLauncher dentro do PRoot.
# Estágio 1 compila Box64 e Turnip; estágio 2 é a raiz final, só com o necessário.

FROM debian:trixie AS build
RUN apt-get update && apt-get install -y --no-install-recommends \
      ca-certificates git cmake ninja-build meson pkg-config gcc g++ python3 \
      python3-mako python3-yaml python3-packaging bison flex glslang-tools \
      libdrm-dev libx11-dev libx11-xcb-dev libxcb1-dev libxcb-dri3-dev libxcb-present-dev \
      libxcb-shm0-dev libxcb-randr0-dev libxcb-sync-dev libxcb-xfixes0-dev libxshmfence-dev \
      libxrandr-dev libxext-dev libxxf86vm-dev libexpat1-dev zlib1g-dev libzstd-dev

ARG BOX64_REF
RUN git clone --depth 1 --branch "$BOX64_REF" https://github.com/ptitSeb/box64 /src/box64 \
 && cmake -S /src/box64 -B /src/box64/build -G Ninja \
      -DARM_DYNAREC=ON -DCMAKE_BUILD_TYPE=RelWithDebInfo -DCMAKE_INSTALL_PREFIX=/usr \
 && ninja -C /src/box64/build \
 && DESTDIR=/out ninja -C /src/box64/build install

# Turnip (Vulkan para Adreno) falando direto com o driver KGSL do Android.
ARG MESA_REF
RUN git clone --depth 1 --branch "$MESA_REF" https://gitlab.freedesktop.org/mesa/mesa.git /src/mesa \
 && meson setup /src/mesa/build /src/mesa --prefix=/usr --libdir=lib/aarch64-linux-gnu \
      -Dbuildtype=release -Dplatforms=x11 \
      -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dgallium-drivers= \
      -Dopengl=false -Dgles1=disabled -Dgles2=disabled -Degl=disabled -Dglx=disabled \
      -Dgbm=disabled -Dllvm=disabled -Dvalgrind=disabled -Dlibunwind=disabled \
      -Dzstd=enabled -Dvulkan-layers= -Dtools= \
 && ninja -C /src/mesa/build \
 && DESTDIR=/out meson install -C /src/mesa/build --no-rebuild

FROM debian:trixie AS rootfs
RUN apt-get update && apt-get install -y --no-install-recommends \
      xvfb x11-xkb-utils xkb-data libvulkan1 ca-certificates \
      libx11-6 libx11-xcb1 libxcb-dri3-0 libxcb-present0 libxcb-shm0 libxcb-randr0 libxcb-sync1 \
      libxcb-xfixes0 libxshmfence1 libxrandr2 libxext6 libxxf86vm1 libxrender1 libxcursor1 \
      libxi6 libxinerama1 libxcomposite1 libdrm2 libexpat1 zlib1g libzstd1 \
      libfreetype6 libfontconfig1 libgnutls30t64 libasound2t64 \
 && rm -rf /var/lib/apt/lists/* /var/cache/apt/* /usr/share/doc /usr/share/man \
      /usr/share/info /usr/share/locale /usr/share/lintian
COPY --from=build /out/ /
RUN useradd -m -u 1000 xuser \
 && mkdir -p /tmp/.X11-unix /etc/trucklauncher \
 && chmod 1777 /tmp /tmp/.X11-unix
