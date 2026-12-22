<div align="center">
  <img src="app/src/main/res/drawable-nodpi/ic_muse_mascots.png" width="190" alt="Muse Multi Mascots" />

  <h1>Muse Multi</h1>

  <p>
    <strong>Container multi-akun Android untuk muse.ai dengan isolasi sesi penuh dan tampilan kartu geser.</strong>
  </p>

  <p>
    <em>Lightweight Android multi-profile container for muse.ai: isolated WebView sessions, swipe-up gradient card deck, live weekly/additional token popup, custom gallery avatars, and in-app unread message badges.</em>
  </p>

  <p>
    <a href="https://github.com/peraja/muse-multi/releases/download/v1.4.6/MuseMulti-v1.4.6.apk">
      <img src="https://img.shields.io/badge/DOWNLOAD_APK_(.APK)-V1.4.6_%E2%80%A2_~1.8_MB-2D7FF9?style=for-the-badge&labelColor=4A4D55" alt="Download APK v1.4.6" />
    </a>
    &nbsp;
    <a href="https://github.com/peraja/muse-multi/releases/tag/v1.4.6">
      <img src="https://img.shields.io/badge/HALAMAN_RELEASES-CHANGELOG-1F2328?style=for-the-badge&logo=github&labelColor=555860" alt="Halaman Releases" />
    </a>
  </p>

  <p>
    <img src="https://img.shields.io/badge/OS-Android_8.0%2B_(API_26%2B)-2D7FF9?style=flat-square&labelColor=4A4D55" alt="Android 8.0+" />
    <img src="https://img.shields.io/badge/Built_with-Kotlin_%2B_Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white&labelColor=4A4D55" alt="Built with Kotlin + Compose" />
    <img src="https://img.shields.io/badge/Install-Direct_APK-189E68?style=flat-square&labelColor=4A4D55" alt="Direct APK" />
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-F2994A?style=flat-square&labelColor=4A4D55" alt="MIT License" /></a>
  </p>

  <p>
    <a href="#download">Download</a> &bull;
    <a href="#fitur-utama">Fitur Utama</a> &bull;
    <a href="#cara-pakai">Cara Pakai</a> &bull;
    <a href="#build-dari-source">Build dari Source</a> &bull;
    <a href="#english-guide">English Guide</a>
  </p>

  <br />

  <a href="https://github.com/peraja/muse-multi/releases/latest">
    <img src="assets/muse-multi-flyer.jpg" width="420" alt="Flyer Muse Multi — Multi Account, Pantau Sisa Token, Komunikasi Antar Agent" />
  </a>
</div>

---

## Download

Unduh file installer langsung tanpa perlu build ulang:

- **Direct APK (`v1.4.6` Universal)**: [MuseMulti-v1.4.6.apk](https://github.com/peraja/muse-multi/releases/download/v1.4.6/MuseMulti-v1.4.6.apk) (~1.8 MB, mendukung `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`)
- **Semua Rilis & Catatan Perubahan**: [GitHub Releases](https://github.com/peraja/muse-multi/releases)

### Langkah Pemasangan
1. Unduh file **`MuseMulti-v1.4.6.apk`** di perangkat Android (minimal Android 8.0 / API 26).
2. Buka file APK lalu izinkan pemasangan dari sumber tidak dikenal jika diminta sistem.
3. Jalankan **Muse Multi**, buat kartu akun baru, dan login ke `https://muse.ai` pada masing-masing profil.

---

## Fitur Utama

- **Dompet Kartu Akun (Swipe-Up Deck)**: Profil akun tersusun bertumpuk seperti kartu dengan gradien warna berbeda, pita blur di bagian bawah, serta efek bunyi *card-flick* dan getaran ringan tiap kali digeser ke atas atau ke bawah.
- **Popup Sisa Token Weekly & Additional**: Ketuk badan kartu untuk memeriksa sisa kuota Weekly, tanggal reset, dan Additional Tokens beserta tombol kelola cepat. Ketuk ikon panah masuk (`↗`) untuk langsung masuk ke sesi akun.
- **Grid Mini 3 Kolom**: Semua profil akun tampil ringkas di bawah tumpukan kartu supaya perpindahan akun tetap cepat tanpa scroll jauh.
- **Avatar Galeri & Tema Kartu**: Pilih foto langsung dari galeri HP (tersimpan lokal secara permanen), pakai 7 ikon bawaan, atau ganti 6 tema gradien kartu.
- **Toolbar Navigasi di Atas WebView**: Tombol **Home**, dropdown **Ganti Akun** cepat (beserta avatar dan sisa kuota), **Sync Kuota**, **Reload**, serta pintasan **Chats**, **Search**, dan **Settings** tanpa menutupi layar chat.
- **Badge Pesan Masuk Dalam Aplikasi**: Tab akun yang aktif di RAM tetap memantau balasan baru di latar belakang dan menyalakan ikon pesan merah di kartu akun, grid mini, bottom bar, serta dropdown toolbar. Begitu akun dibuka, badge otomatis hilang.
- **Auto-Approve (Opsional, default mati)**: Saat diaktifkan di Pengaturan, aplikasi otomatis mengklik tombol persetujuan Muse pada akun yang aktif di RAM, termasuk yang berjalan di latar belakang, dengan hitungan audit per akun pada kartu akun. Akun yang belum dibuka tidak dipindai.
- **Auto-Update dari GitHub Releases**: Otomatis memeriksa rilis terbaru dari repo GitHub saat aplikasi dibuka, menampilkan banner & popup catatan rilis, mengunduh APK dengan progress bar, dan membuka installer Android langsung dari dalam aplikasi.
- **Monitor & Manajemen Sesi**: Pantau waktu respon `muse.ai`, pemakaian RAM perangkat, heap aplikasi, grafik aktivitas 7 hari, status kuota semua akun dengan tombol `Sync` / `Buka`, serta tombol **Bebaskan** untuk melegakan memori WebView tanpa menghapus login.

---

## Cara Pakai

| Aksi | Cara Melakukan |
| :--- | :--- |
| **Ganti kartu di depan** | Geser kartu ke **atas** atau **bawah**, atau ketuk salah satu kotak di **Grid Mini 3 Kolom** |
| **Cek sisa token Weekly & Additional** | Ketuk **badan kartu** depan untuk membuka popup kuota & menu akun |
| **Masuk ke akun `muse.ai`** | Ketuk tombol lingkaran panah **`↗`** di kartu utama atau di grid mini |
| **Ganti foto avatar / warna kartu** | Ketuk langsung **avatar** pada kartu, atau pilih **Avatar** dari popup kartu |
| **Pindah akun saat sedang chat** | Ketuk **dropdown nama akun** di toolbar atas WebView, atau ketuk **Home** |
| **Hemat RAM tanpa logout** | Buka tab **Monitor**, lalu tekan **Tutup** per akun atau **Bebaskan RAM** |
| **Obrolan Grup Multi-Akun** | Buka tab **Grup**, ketik `@` untuk memilih akun (atau kirim ke semua), geser kiri untuk balas kutipan, geser kanan untuk tag nama saja |

Tab **Grup (Muse Space)** menyediakan ruang obrolan privat otomatis per perangkat untuk memanggil satu atau beberapa akun Muse secara paralel di latar belakang. Ketuk ikon `⋮` pada tiap pesan untuk **Balas**, **Kirim ulang ke Muse**, atau **Hapus** pesan satuan.

---

## Build dari Source

### Prasyarat
- JDK 17 atau JDK 21
- Android SDK (`compileSdk 34`, `minSdk 26`, `build-tools 34.0.0`)

### Perintah Build
```bash
# Debug APK
./gradlew assembleDebug

# Release APK (siapkan keystore.properties terlebih dahulu)
./gradlew assembleRelease
```

---

## English Guide

**Muse Multi** is a native Android container (`Kotlin` + `Jetpack Compose` + `androidx.webkit` `ProfileStore`) for running multiple isolated `https://muse.ai` accounts on a single device.

- **Direct Download**: Grab the latest APK from [Releases](https://github.com/peraja/muse-multi/releases/latest) (`Android 8.0+ / API 26+`).
- **Isolated Profiles**: Every account keeps separate cookies, localStorage, and WebView data.
- **Card-Stack Switcher**: Swipe up or down to cycle accounts with tactile sound, tap a card to inspect Weekly/Additional token quotas, and tap `↗` to enter the workspace.
- **Direct Connection**: No proxy or third-party server is used; all chats and quotas connect directly to `https://muse.ai` over HTTPS (`usesCleartextTraffic="false"`).

---

## Lisensi

Proyek ini menggunakan lisensi **MIT**. Lihat file [LICENSE](LICENSE) untuk detail lengkap.
