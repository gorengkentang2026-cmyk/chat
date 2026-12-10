# OmniChat — Aplikasi Chat Hybrid Semua Jaringan (Android Kotlin + iOS SwiftUI + Ktor Server)

Aplikasi chat lintas platform berbasis **Kotlin Multiplatform (KMP)** yang dirancang untuk bekerja di **semua kondisi jaringan**:

1. **Internet (Wi-Fi / Seluler 4G/5G / Ethernet)** → Menggunakan **WebSocket** (`WebSocketChatClient`) dengan *exponential backoff auto-reconnect* dan sinkronisasi riwayat pesan.
2. **Tanpa Internet / Lokal (Wi-Fi / Hotspot / Bluetooth)** → Otomatis beralih ke **Local P2P** (`AndroidLocalP2PTransport` via `NsdManager` + TCP Socket; `IosLocalP2PTransport` via `MultipeerConnectivity`).
3. **Offline Total** → Pesan disimpan ke **Offline Outbox Queue** (`MessageStore`) dan otomatis terkirim saat salah satu jaringan tersedia kembali.

## Struktur Proyek

- `server/` — Backend WebSocket Ktor (Netty) + endpoint `/health` & `/ws/chat`.
- `shared/` — Modul Kotlin Multiplatform (`commonMain`, `androidMain`, `iosMain`, `commonTest`):
  - `HybridChatEngine` — Orkestrator prioritas jaringan (WebSocket → P2P Lokal → Offline Queue).
  - `NetworkMonitor` — `ConnectivityManager` (Android) & `nw_path_monitor` (iOS).
  - `LocalP2PTransport` — `NsdManager` + TCP Socket (Android) & `MultipeerConnectivity` bridge (iOS).
- `composeApp/` — Aplikasi Android dengan **Jetpack Compose** & Material 3.
- `iosApp/` — Aplikasi iOS dengan **SwiftUI** & **MultipeerConnectivity**.

## Cara Menjalankan

### 1. Jalankan Server WebSocket Lokal (`:server`)
Buka proyek di Android Studio / IntelliJ IDEA (atau jalankan dengan JDK 17+ & Gradle):
```bash
./gradlew :server:run
```
Server berjalan di `http://0.0.0.0:8080` (`ws://localhost:8080/ws/chat`, cek status di `http://localhost:8080/health`).

### 2. Jalankan Aplikasi Android (`:composeApp`)
1. Buka folder proyek ini di **Android Studio**.
2. Pilih konfigurasi `composeApp` dan jalankan di Emulator atau perangkat Android.
   - Default URL untuk Android Emulator adalah `ws://10.0.2.2:8080/ws/chat`.
   - Untuk perangkat fisik di Wi-Fi yang sama, ubah URL di ikon **Pengaturan** ke `ws://<IP-LAPTOP>:8080/ws/chat`.

### 3. Jalankan Aplikasi iOS (`iosApp`)
1. Di macOS dengan Xcode terinstal, generate framework KMP terlebih dahulu:
   ```bash
   ./gradlew :shared:linkDebugFrameworkIosSimulatorArm64
   ```
2. Buat atau buka proyek Xcode di `iosApp/`, tambahkan `iosApp/iosApp/*.swift` dan `Info.plist`, lalu link `Shared.framework` dari `shared/build/bin/iosSimulatorArm64/debugFramework/`.
3. Jalankan di iOS Simulator atau iPhone fisik.

### 4. Menjalankan Unit Test
```bash
./gradlew :shared:jvmTest :server:test
```
(atau `./gradlew :shared:testDebugUnitTest :server:test`)
