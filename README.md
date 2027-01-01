# charge_pause + Bypass Charging QS

Modul KernelSU **Bypass charging / Jeda Isi Daya** (`charge_pause`) beserta plugin Quick Settings & overlay mengambang (`com.opencode.charge_pause_qs`) untuk Xiaomi Mi 17 (`pudding`, OS4 / Android 17).

## Isi repo

| Path | Keterangan |
|---|---|
| `module/` | Sumber modul KernelSU `charge_pause` (siap di-zip → `charge_pause.zip`) |
| `module/scripts/control.sh` | Inti kontrol `charge_enable` / `quick_charge/mode_enable`, snapshot daya & auto-restore saat boot |
| `module/webroot/` | WebUI modul (grafik arus, autorefresh, checkbox overlay) |
| `module/service.sh` | Restore niat terakhir sekali saat boot (tanpa watchdog) |
| `app/` | Sumber Android APK `com.opencode.charge_pause_qs` |
| `signing/debug.p12` | Kunci tanda tangan tetap agar update APK tidak bentrok |
| `.github/workflows/build.yml` | Build APK + zip modul → release `latest` |

## Cara pasang

1. **Modul**: unduh `charge_pause.zip` dari [release `latest`](https://github.com/fajarnsp4-svg/charge-pause-qs/releases/tag/latest), install lewat **KernelSU Manager → Modules → Install from storage**, lalu reboot.
2. **APK**: unduh `app-debug.apk` dari release yang sama, install (`adb install -r app-debug.apk` atau langsung di HP).
3. **Izin wajib** (tanpa ini tile & overlay tidak bekerja):
   - **Akses root KernelSU** untuk `com.opencode.charge_pause_qs` (KSU Manager → aplikasi → Grant root). Bisa juga lewat CLI:
     ```sh
     /data/adb/ksu/bin/ksud profile get com.opencode.charge_pause_qs | sed 's/"stored": false/"stored": true/'
     ```
     lalu set `allow_su: true` + root section lewat `ksud profile set -`.
   - **Tampilkan di atas aplikasi lain** (`SYSTEM_ALERT_WINDOW`) — `appops set com.opencode.charge_pause_qs SYSTEM_ALERT_WINDOW allow`.
   - **Notifikasi** (`POST_NOTIFICATIONS`) untuk foreground service.
4. Tambahkan tile **Bypass Charging** (`custom(com.opencode.charge_pause_qs/.ChargeTileService)`) ke Quick Settings.

## Cara pakai

- **Tile QS “Bypass Charging”**: ketuk untuk pause/resume. Tampilan tile berubah seketika (optimistic), lalu satu pemanggilan `su` menjalankan `control.sh pause|resume` dan menyinkronkan status akhir + overlay.
- **WebUI modul**: grafik arus baterai realtime, autorefresh (2 detik), dan checkbox **overlay**.
  - Menyalakan checkbox menulis `/data/adb/modules/charge_pause/state/overlay_enabled=1`, mereset `state/overlay_history`, lalu menjalankan `am start-foreground-service -n com.opencode.charge_pause_qs/.BatteryOverlayService`.
  - Mematikan checkbox menulis `0` dan menjalankan `am stop-service`.
- **Overlay mengambang**: fixed di **atas tengah, sedikit ke kiri**, semi-transparan, menampilkan hanya:
  - nilai arus baterai (mis. `+386 mA`),
  - suhu baterai (mis. `33.2°C`),
  - **grafik arus baterai** (60 sampel terakhir dari `overlay_history`; garis 0, oranye saat baterai menyuap / bypass, hijau saat mengisi).
  - Ketuk overlay untuk toggle bypass, tombol `×` menutup overlay sekaligus mematikan flag `overlay_enabled`.

Overlay mengikuti **flag checkbox WebUI** secara mandiri, jadi tetap tampil walau bypass belum aktif.

## Perilaku `control.sh`

- Node: `charge_enable` (`charge_interface` / `xm_power`), `quick_charge/mode_enable`, `real_type`, `power_supply/battery`.
- `pause`: tulis `state/paused=1` lebih dulu, matikan `charge_enable` (`ksu_probe buck 0`, fallback `online buck 0`, maks 2 pass). USB/UCSI memakai `qc_off`; **Wireless selalu `qc_on`** agar RX meminta profil daya lebih tinggi meski `charge_enable=0`.
- `resume`: tulis `state/paused=0`, `qc_on`, then `charge_enable=1` (maks 3 pass).
- `boot`: `service.sh` memulihkan niat terakhir dari `state/paused` sekali saat boot, tanpa daemon/watchdog.
- `status` / `state`: snapshot atomik (arus baterai, kapasitas, volt sumber, suhu baterai & PMIC, kesehatan baterai) untuk WebUI & overlay.

State runtime disimpan di `/data/adb/modules/charge_pause/state/` (`paused`, `autorefresh`, `overlay_enabled`, `graph_history`, `overlay_history`) dan sengaja **tidak** ikut di-commit.

## Build

Setiap push ke `master` menjalankan GitHub Actions:
- `gradle :app:assembleDebug` memakai `signing/debug.p12` (tanda tangan stabil).
- `module/` di-zip menjadi `charge_pause.zip`.
- Keduanya dipublish ke release bergulir `latest`.

## Troubleshooting

| Gejala | Penyebab / Solusi |
|---|---|
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | APK lama ditandatangani kunci lain → uninstall dulu, lalu install APK dari repo ini. Update berikutnya aman dengan `install -r`. |
| Tile / overlay tidak muncul | Akses root KSU untuk `com.opencode.charge_pause_qs` belum di-grant, atau izin `SYSTEM_ALERT_WINDOW` belum aktif. |
| Overlay langsung hilang | `state/overlay_enabled` bernilai `0` (checkbox WebUI mati / tombol `×` ditekan). Aktifkan lagi dari WebUI. |
| Ingin rollback modul | Buat `/data/adb/modules/charge_pause/disable` lalu reboot, atau uninstall modul dari KSU Manager. |
