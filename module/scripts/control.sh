#!/system/bin/sh
# Bypass charging / Jeda Isi Daya (charge_enable).
# v2.59: Wireless boost selalu aktif tanpa opsi WebUI. Saat jeda dan sumber
#        Wireless, mode_enable dibiarkan hidup supaya RX meminta profil daya
#        lebih tinggi; charge_enable tetap 0. USB/UCSI tetap qc_off.
#        Logger diagnostik dihapus; satu snapshot atomik dipakai report.

RT=/sys/devices/platform/soc/soc:mca_business_charger/real_type
CE=/sys/devices/platform/soc/soc:mca_charge_interface/charge_enable
[ -e "$CE" ] || CE=/sys/class/xm_power/charger/charge_interface/charge_enable
QCMODE=/sys/class/xm_power/charger/quick_charge/mode_enable
BAT=/sys/class/power_supply/battery
USB=/sys/class/power_supply/usb
CP=/sys/devices/virtual/xm_power/cp_master
# Rail sistem asli (VPH_PWR) dari ADC PMIC. Beda dengan VBUS/CP vbus.
VPH=/sys/devices/platform/soc/c400000.arbiter/spmi-0/0-00/c426000.spmi:pmk8850@0:vadc@9000/iio:device0/in_voltage_pmih010x_vph_pwr_input
# Suhu: baterai dari power_supply (persepuluh °C), die PMIC utama dari ADC (m°C).
TEMP_BAT=/sys/class/power_supply/battery/temp
TEMP_PMIC=${VPH%/*}/in_temp_pmih010x_die_temp_input

UCSI=$(ls -d /sys/class/power_supply/ucsi* 2>/dev/null | head -1)
WLESS=/sys/class/power_supply/wireless

STATE_DIR=/data/adb/modules/charge_pause/state
STATE=$STATE_DIR/paused
mkdir -p "$STATE_DIR" 2>/dev/null

N() {
  v=$(cat "$1" 2>/dev/null)
  case "$v" in ''|*[!0-9-]*) echo 0 ;; *) echo "$v" ;; esac
}

numstr() {
  case "$1" in ''|*[!0-9-]*) echo 0 ;; *) echo "$1" ;; esac
}

# Semua node dibaca sekali. Turunan apa pun dihitung dari variabel S_* yang
# sama, jadi semua angka yang dilaporkan berasal dari satu snapshot.
snap() {
  S_CE=$(cat "$CE" 2>/dev/null)
  S_QC=$(cat "$QCMODE" 2>/dev/null)
  S_PAUSED=$(wanted)

  S_BAT_UA=$(N "$BAT/current_now")
  S_BAT_MA=$((S_BAT_UA / 1000))
  S_BAT_PCT=$(cat "$BAT/capacity" 2>/dev/null)
  S_BAT_V_UV=$(N "$BAT/voltage_now")
  S_BAT_V_MV=$((S_BAT_V_UV / 1000))
  S_TEMP_BAT=$(cat "$TEMP_BAT" 2>/dev/null)
  S_TEMP_PMIC=$(cat "$TEMP_PMIC" 2>/dev/null)
  S_CHARGE_TYPE=$(cat "$BAT/charge_type" 2>/dev/null)
  S_STATUS=$(cat "$BAT/status" 2>/dev/null)
  S_REAL_TYPE=$(cat "$RT" 2>/dev/null)

  # Arus input yang dipakai tetap dari power_supply/usb/current_now.
  S_USB_UA=$(N "$USB/current_now")
  S_USB_MA=$((S_USB_UA / 1000))
  S_USB_V_UV=$(N "$USB/voltage_now")
  S_USB_V_MV=$((S_USB_V_UV / 1000))
  S_USB_ONLINE=$(cat "$USB/online" 2>/dev/null)

  # uevent adalah snapshot lama: direkam untuk diagnostik, TIDAK dipakai hitung.
  S_UEV=$(cat "$USB/uevent" 2>/dev/null)
  S_UEV_I=$(numstr "$(echo "$S_UEV" | sed -n 's/^POWER_SUPPLY_CURRENT_NOW=//p')")
  S_UEV_V=$(numstr "$(echo "$S_UEV" | sed -n 's/^POWER_SUPPLY_VOLTAGE_NOW=//p')")
  S_UEV_ONLINE=$(echo "$S_UEV" | sed -n 's/^POWER_SUPPLY_ONLINE=//p')
  S_UEV_MA=$((S_UEV_I / 1000))
  S_UEV_MV=$((S_UEV_V / 1000))

  S_UCSI_ONLINE=$(cat "$UCSI/online" 2>/dev/null)
  S_UCSI_UA=$(N "$UCSI/current_now")
  S_UCSI_V_UV=$(N "$UCSI/voltage_now")
  S_UCSI_MA=$((S_UCSI_UA / 1000))
  S_UCSI_V_MV=$((S_UCSI_V_UV / 1000))

  S_WLESS_ONLINE=$(cat "$WLESS/online" 2>/dev/null)
  S_WLESS_UA=$(N "$WLESS/current_now")
  S_WLESS_V_UV=$(N "$WLESS/voltage_now")
  S_WLESS_MA=$((S_WLESS_UA / 1000))
  S_WLESS_V_MV=$((S_WLESS_V_UV / 1000))
  # Batas sisi telepon untuk input nirkabel; nol saat tidak ada PB.
  S_WLESS_PRESENT=$(cat "$WLESS/present" 2>/dev/null)
  S_WLESS_TEMP=$(cat "$WLESS/temp" 2>/dev/null)
  S_WLESS_IN_UA=$(N "$WLESS/input_current_limit")
  S_WLESS_IMAX_UA=$(N "$WLESS/current_max")
  S_WLESS_VMAX_UV=$(N "$WLESS/voltage_max")
  S_WLESS_CTRL_MAX=$(N "$WLESS/charge_control_limit_max")

  S_CP_VUSB=$(N "$CP/vusb")
  S_CP_VBUS=$(N "$CP/vbus")
  S_CP_VPACK=$(N "$CP/vpack")
  S_CP_IBUS=$(N "$CP/ibus")
  S_VPH_UV=$(N "$VPH")
  if [ "$S_VPH_UV" -gt 0 ]; then
    S_VSYS_MV=$((S_VPH_UV / 1000))
  else
    S_VSYS_MV=$S_CP_VBUS
  fi

  # Kesehatan baterai = charge_full / charge_full_design (2 desimal).
  S_HEALTH_FULL=$(N "$BAT/charge_full")
  S_HEALTH_DESIGN=$(N "$BAT/charge_full_design")
  if [ "$S_HEALTH_FULL" -gt 0 ] && [ "$S_HEALTH_DESIGN" -gt 0 ]; then
    x=$(((S_HEALTH_FULL / 100) * 10000 / (S_HEALTH_DESIGN / 100)))
    S_HEALTH_PCT=$(printf '%d.%02d' "$((x / 100))" "$((x % 100))")
  else
    S_HEALTH_PCT='—'
  fi
  S_HEALTH_CYCLES=$(cat "$BAT/cycle_count" 2>/dev/null)
  S_HEALTH=$(cat "$BAT/health" 2>/dev/null)

  # Pilih sumber eksternal. Wireless sering punya usb/online=0 walaupun
  # tegangan power_supply/usb sudah naik, jadi online=0 TIDAK boleh dijadikan
  # alasan mengabaikan suplai. Label tetap Wireless bila wireless yang aktif.
  S_EXT_ONLINE=0
  S_EXT_LABEL='Unknown'
  S_EXT_V_MV=$S_USB_V_MV
  if [ "$S_USB_ONLINE" = 1 ]; then
    S_EXT_ONLINE=1
    S_EXT_LABEL=${S_REAL_TYPE:-USB}
  elif [ "$S_WLESS_ONLINE" = 1 ]; then
    S_EXT_ONLINE=1
    S_EXT_LABEL='Wireless'
    [ "$S_WLESS_V_MV" -ge 3000 ] && S_EXT_V_MV=$S_WLESS_V_MV
  elif [ "$S_UCSI_ONLINE" = 1 ]; then
    S_EXT_ONLINE=1
    S_EXT_LABEL='Type-C'
    [ "$S_UCSI_V_MV" -ge 3000 ] && S_EXT_V_MV=$S_UCSI_V_MV
  elif [ "$S_USB_V_MV" -ge 3000 ] && [ "$S_USB_MA" -gt 20 ]; then
    S_EXT_ONLINE=1
  fi

  S_EXT_I_MA=$S_USB_MA
  # Fallback charge-pump hanya bila vusb benar-benar tinggi (PD), bukan noise 12 mV.
  if [ "$S_CP_VUSB" -gt 4500 ] && [ "$S_CP_IBUS" -gt 50 ] && [ "$S_EXT_I_MA" -lt "$S_CP_IBUS" ]; then
    S_EXT_I_MA=$S_CP_IBUS
  fi

  S_EXT_VALID=0
  if [ "$S_EXT_ONLINE" = 1 ] && [ "$S_EXT_V_MV" -ge 3000 ] && [ "$S_EXT_I_MA" -gt 0 ]; then
    S_EXT_VALID=1
  fi

  # Arus sistem = neraca daya lintas tegangan. + bat_ma = baterai menyuap.
  if [ "$S_EXT_VALID" = 1 ] && [ "$S_VSYS_MV" -ge 3000 ] && [ "$S_BAT_V_MV" -gt 0 ]; then
    S_SYS_MA=$(((S_EXT_V_MV * S_EXT_I_MA + S_BAT_V_MV * S_BAT_MA) / S_VSYS_MV))
  else
    S_SYS_MA=$S_BAT_MA
  fi

  S_READY=1
}

# Wireless boost selalu aktif: hanya Wireless yang memakai qc_on saat bypass.
# USB/UCSI tetap aman dengan qc_off.
want_qc_on() {
  [ "$S_EXT_LABEL" = Wireless ]
}

qc_is_on() {
  case "$(cat "$QCMODE" 2>/dev/null)" in
    ''|*=0*) return 1 ;;
  esac
  return 0
}

qc_policy_ok() {
  if want_qc_on; then qc_is_on; else qc_is_off; fi
}

apply_qc_policy() {
  qc_policy_ok && return 0
  if want_qc_on; then qc_on; else qc_off; fi
}

wanted() {
  p=$(cat "$STATE" 2>/dev/null)
  case "$p" in
    0|1) echo "$p" ;;
    *) ce=$(cat "$CE" 2>/dev/null); [ "${ce##* }" = 0 ] && echo 1 || echo 0 ;;
  esac
}

set_state() {
  printf '%s\n' "$1" > "$STATE" 2>/dev/null
}

ce_last() {
  ce=$(cat "$CE" 2>/dev/null)
  echo "${ce##* }"
}

# all 0 -> div4_en=0 div2_en=0 div1_en=0, charger tidak naik ke 9/12/15V.
qc_off() { printf '%s\n' 'all 0' > "$QCMODE" 2>/dev/null; }
qc_on()  { printf '%s\n' 'all 1' > "$QCMODE" 2>/dev/null; }

qc_is_off() {
  case "$(cat "$QCMODE" 2>/dev/null)" in
    ''|*=1*) return 1 ;;
  esac
  return 0
}

# State ditulis lebih dulu supaya aksi berikutnya tidak saling menimpa.
# Maksimal 2 pass (~0,25 dtk). Ini BUKAN loop berjalan.
do_pause() {
  set_state 1
  [ -w "$CE" ] || return 1
  # Label sumber dibaca dulu supaya opsi Wireless boost bisa diputuskan.
  snap
  i=0
  while [ "$i" -lt 2 ]; do
    if want_qc_on; then qc_on; else qc_off; fi
    printf '%s\n' 'ksu_probe buck 0' > "$CE" 2>/dev/null
    if [ "$(ce_last)" != 0 ]; then
      # Fallback bila ksu_probe diabaikan driver.
      printf '%s\n' 'online buck 0' > "$CE" 2>/dev/null
    fi
    [ "$(ce_last)" = 0 ] && qc_policy_ok && break
    i=$((i + 1))
    [ "$i" -lt 2 ] && sleep 0.25
  done
  return 0
}

# Maksimal 3 pass (~0,5 dtk) karena driver kadang menahan eff_client.
do_resume() {
  set_state 0
  [ -w "$CE" ] || return 1
  i=0
  while [ "$i" -lt 3 ]; do
    qc_on
    printf '%s\n' 'ksu_probe buck 1' > "$CE" 2>/dev/null
    [ "$(ce_last)" = 1 ] && break
    i=$((i + 1))
    [ "$i" -lt 3 ] && sleep 0.25
  done
  return 0
}

report() {
  [ -e "$CE" ] || { echo "available=0"; echo "paused=0"; echo "error=Node tidak ada"; return; }
  snap
  # Status dipanggil tiap 2 detik; cukup untuk menyesuaikan qc bila sumber
  # berubah dari USB ke Wireless tanpa daemon atau toggle tambahan.
  if [ "$(wanted)" = 1 ]; then apply_qc_policy; fi
  echo "available=1"
  echo "paused=$S_PAUSED"
  echo "ce=$S_CE"
  echo "qc=$S_QC"
  # Arus mentah: + = keluar baterai (suplai sistem), - = masuk baterai (diisi).
  echo "bat_ma=$S_BAT_MA"
  echo "bat_capacity=$S_BAT_PCT"
  echo "usb_ma=$S_EXT_I_MA"
  echo "vusb_mv=$S_USB_V_MV"
  echo "vbus_mv=$S_CP_VBUS"
  echo "vsys_mv=$S_VSYS_MV"
  echo "vpack_mv=$S_CP_VPACK"
  echo "vbat_mv=$S_BAT_V_MV"
  echo "temp_bat=$S_TEMP_BAT"
  echo "temp_pmic=$S_TEMP_PMIC"
  echo "charge_type=$S_CHARGE_TYPE"
  echo "status=$S_STATUS"
  echo "usb_online=$S_USB_ONLINE"
  echo "usb_type=$S_REAL_TYPE"
  echo "health_pct=$S_HEALTH_PCT"
  echo "health_full_mah=$((S_HEALTH_FULL / 1000))"
  echo "health_design_mah=$((S_HEALTH_DESIGN / 1000))"
  echo "health_cycles=$S_HEALTH_CYCLES"
  echo "health=$S_HEALTH"
  echo "ext_online=$S_EXT_ONLINE"
  echo "ext_valid=$S_EXT_VALID"
  echo "ext_v_mv=$S_EXT_V_MV"
  echo "ext_i_ma=$S_EXT_I_MA"
  echo "ext_label=$S_EXT_LABEL"
  return 0
}

boot() {
  i=0
  while [ $i -lt 60 ] && [ ! -w "$CE" ]; do
    i=$((i + 1))
    sleep 1
  done
  [ -w "$CE" ] || return 0
  # Pulihkan niat terakhir, bukan selalu normal.
  if [ "$(wanted)" = 1 ]; then do_pause; else do_resume; fi
  return 0
}

case "$1" in
  status) report ;;
  state)
    if [ -e "$CE" ]; then echo "available=1"; echo "paused=$(wanted)";
    else echo "available=0"; echo "paused=0"; fi ;;
  pause)
    do_pause || { echo "available=0"; echo "paused=0"; echo "error=butuh root"; exit 1; }
    report ;;
  resume)
    do_resume || { echo "available=0"; echo "paused=0"; echo "error=butuh root"; exit 1; }
    report ;;
  boot) boot ;;
  *) echo "usage=status|state|pause|resume|boot"; exit 2 ;;
esac
