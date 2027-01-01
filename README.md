# charge-pause-qs

Plugin Quick Settings / overlay untuk modul KernelSU `charge_pause` ("Jeda Isi Daya") di Xiaomi Mi 17 (pudding / OS4 A17).

- Package: `com.opencode.charge_pause_qs`
- QS tile: toggle `sh /data/adb/modules/charge_pause/scripts/control.sh pause|resume`
- Overlay service (`BatteryOverlayService`): notifikasi foreground saat jeda aktif (dipicu oleh checkbox "overlay" di WebUI modul)

Butuh root (KernelSU) dan modul `charge_pause` terpasang.
