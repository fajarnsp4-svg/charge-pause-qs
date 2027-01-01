# charge-pause-qs

Plugin Quick Settings + floating overlay untuk modul KernelSU `charge_pause` ("Bypass Charging") di Xiaomi Mi 17 (pudding / OS4 A17).

- Package: `com.opencode.charge_pause_qs`
- QS tile **Bypass Charging**: toggle instan (optimistic) lewat root `sh /data/adb/modules/charge_pause/scripts/control.sh pause|resume`, satu pemanggilan `su` untuk aksi + status.
- `BatteryOverlayService`: **overlay mengambang** berisi **grafik arus baterai (mA)**, **suhu baterai**, dan **arus baterai** (draggable, ketuk untuk toggle bypass, tombol × untuk menutup) + foreground notification. Dikendalikan langsung oleh checkbox **overlay** di WebUI modul:
  - WebUI menulis `/data/adb/modules/charge_pause/state/overlay_enabled` dan memanggil `am start-foreground-service|stop-service -n com.opencode.charge_pause_qs/.BatteryOverlayService`.
  - Sampel arus baterai dicatat ke `/data/adb/modules/charge_pause/state/overlay_history` (di-reset WebUI saat overlay dinyalakan).
  - Butuh izin "Tampilkan di atas aplikasi lain" (`SYSTEM_ALERT_WINDOW`); jika belum diberikan, notifikasi akan mengarahkan ke pengaturan.

Butuh root (KernelSU) dan modul `charge_pause` aktif.
