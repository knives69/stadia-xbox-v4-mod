#!/usr/bin/env python3
"""
Standalone zero-dependency patcher for Stadia Xbox Controller Firmware v2.3-final.bin.
Produces v2.3-xbox-v4.5-mod.bin locally without requiring an ARM compiler.

Usage:
    python patch_v23.py v2.3-final.bin [output.bin] [--stick-dz 6.0] [--trigger-dz 2.5]
                        [--keep-service-changed] [--no-connect-only-adv]

Built from src/stadia_v4_mod.c + src/stadia_v4_stubs.s (100% open-source payload).
No Google or wxl0055 firmware binaries are distributed by this repository.
"""

import argparse
import base64
import hashlib
import struct
import sys

V23_FINAL_SHA256 = "50f9bbc3decbc805a8912b709b20ef839e2ec90b769bdc4c2ec40b1aa01e421e"
DEFAULT_OUT_SHA256 = "8c3e896fda7431eb288d6cb3db573acbc8c5cc1fb431834e4571b4befb3f1bb8"
TESLA_OUT_SHA256 = "85f4bdaf38f089f5f18412e8e37884b5f342f3258cd55c778f104fd831120158"
PAYLOAD_OFF = 0x106120

# Compiled open-source Thumb-2 payload from src/stadia_v4_mod.c + src/stadia_v4_stubs.s (3516 bytes)
PAYLOAD_B64 = (
    "WGJveCBXaXJlbGVzcyBDb250cm9sbGVyAAAAAE1pY3Jvc29mdAAAADE5MTQAAAAA1W4UYBC1BEYY"
    "I2NgAiOE+CwwBPEJAChJGCIoS5hHIEYQvSdJJ0rA+EsQwPhPICZLGEcj8AIDI/AIAyP0AGNwRyJL"
    "xPgUMXBHELXf+ITA4EePsyBMIEZA8sQxH0uYRwyoACGMIh1LmEcvqAAhjCIbS5hHCSMCIo34ODCN"
    "+FwgjfjEMI346CAoRgypFUuYR8CyiLkEI434MTAoRi+pEUuYR8CyQLkgRgypACIPS5hHIEYvqQ5L"
    "mEcQvSBhFGCh0xNgBwb/BgADAIBF2gVgSGEUYF0WEGD4ewAgIYkNYJHPE2C9EAhg6Q4IYO2JDWAT"
    "ig1gLenwR4KwCpwWRplGD0aARkTqAQVkKgi/VeoJACXQVeoGABXQAPBG+JCxDfEHAQ3xBgIN8QUD"
    "eCBP8AAJzfgAkADwY/id+AdwnfgGYJ34BUBI9ltcCpTG8g0MQEY5RjJGS0YCsL3o8EdgR0r2wBpF"
    "8lRBwvICCsTyQSHa+DAAiELN0dr4PAAAKMnQRPZPUdr4AADF8jRhiELH0UPyGWDG8g0AgEfa+AQQ"
    "QBpA9rcxiEK12brnELVK9sAURPZPUcLyAgTF8jRhIGiIQgrRQ/IZYMbyDQCAR2FoQBpA9rgxiEIR"
    "00/2kBDC8gEAAWgPKQrYAOsBEEz2AAHC8gEBgGiIQgHRASAQvQAgEL0t6fBBSvbwF0XyVEXC8gIH"
    "xPJBJd34GMA+aK5CFtF+aKaxfmhP8AAO/yS2+IBx1viEYQMuDdBKL0/wAAZP8AAICtgnLyXZjCS0"
    "JgXgT/AADv8kACZP8AAIDvsA90jygQVGQ7zxAA8E+wDwBfsH9wX7BvYF+wDwT+rXVw9wT+rWURFw"
    "T+rQUBhwGL+M+ACAvejwgU/wNw7/JgAkDy84v0/wAQg4v0/w/w44vwAm1OcQtYKwT/bRcQRGxvIH"
    "AYhHfLFK9vAQwvICAERgtPiAEQGB1PiEEcFgRfJUQcTyQSEBYP/3Y//YsQ3xBwEN8QYCDfEFA3gg"
    "ACQAlP/3gv+d+AcQSvLEcJ34BiBI9ltcnfgFQMLyAADG8g0MACMAlOBHArAQvYC1grBI9qksxvIF"
    "DGizBCkr00r2wB5E9k9TwvICDsXyNGPe+AAgmkIf0Z74JiBjKhvYnvgmIAOIQIhF9ilOU0PA8o8u"
    "UEOj+w4joPsOAo34BDAYCo34BQAQCo34BwABqI34BiDgRwKwgL0CsL3ogEBgRwAAcLWEsAApAPCh"
    "gAxoACwA8J2ASmgIKkDwmYBieFoqadEmeKbxpQIBKmTYlPgCwGN5pXnieYPqDAOU+APAa0AleVpA"
    "guoMAmpA0rJaKlLRpS5A8ISAQ/IZYET2T1ZK9sAVxvINAMXyNGbC8gIFgEcpaLFCFNAAIQAiqVQB"
    "MjAq+9HF6QBgqGBP9v9x6YP/IYX4IBBkIYX4JhAIIYX4KhCheAMpmL8pd+F4ZCmYv4X4JhAheQIp"
    "mL+F+CcQYXkBKZi/hfgoEKF5/ykD0AHwfgGF+CkQAPWCck/0DEGl+C0QyCGF+C8QASqYvwEiACDF"
    "6QUgaHdW4Er2wBJE9k9WwvICAsXyNGYTaLNCINGS+CYwYysc2JL4JiAAIwKpAL8AvwC/5lzOVAEz"
    "CCv60eN4JnlTQ3JDQfJ7RpsIkghzQ3JDWwyN+AswUgyN+AwgIeBC8iFSxvIUAgSwvehwQBBHZCG8"
    "8WQPT/ADAq34CCAov4xGZC1P8AACjfgLwI34CiA4vylGjfgPII34DBD/Ia34DRACqULyIVIAkQgh"
    "AZFpRsbyFAKQRwSwcL0AAHmzsLWIsARGCGgAIgeSB6oDaAhGEUaYR0/wDQEgsweaCioh0wF4Aykd"
    "0QAhDfESBUJcalQBMQop+tEoRgDwHPhG8lAQQvKxMsbyFAABqc3pAQUKIAOQxvIUAiBGkEcBRgLg"
    "DSED4A0hCLC96LBACEZwRwAAAAAAAC3p8E+DsIJGQ/IZYET2T1VK9sAWxvINAMXyNGXC8gIGgEcx"
    "aINGqUIB0XBoGeAAIAAhAL8AvwC/cFQBMTAp+9HG6QBbxvgIsE/2/3Dwg/8ghvggAGQghvgmAAgg"
    "hvgqAFhGq+sAAEDy3VGIQgzTxvgIsAAgcHcIIab4IwCG+CUAsGFxhYb4LADG+ASwmvgCIALwAwDB"
    "HrH6gfHC80AIT+pREQzRAvD+Aor4AiCW+CUgT/ABCYb4JJAAKgDwxYBP8AAJlvgjILjxAA+G+CUQ"
    "QPCAgHKzMGmr6wAAwAgiKCjYlvgkACi7MH8L9YJxT/ABCQEpAPEBAE3yACIA8AMAMHdN8gAjT+rA"
    "AJi/SUbA8twCxPIAA7QnwkDDQIb4LSAn+gDwhvguMIb4LwAAIMbpBRBwdwggcIWW+CcQACCG+CwA"
    "6bGa+AQAAPAV+4r4BACa+AUAlvgnEADwDfuK+AUAmvgGAJb4JxAA8AX7ivgGAJr4BwCW+CcQAPD9"
    "+or4BwCW+CgAqLGa+AMAICIA8IcBAupQAgDwIAMRRAgiQepDAQLqUAIA8AgAEURB6kAAivgDAF/q"
    "i2BP8AEMQPFggZb4KRAAKQDwW4Ga+AMAiEOK+AMAVOEaucb4ELCG+CQQAygC0U/wAQxK4Zr4BgBv"
    "8H8DmvgHIADxYwHJsscpgOoDAYLqAwAD02My0rLGKgLYASKG+CQgyrLDsgHr0hGAIkmyAOvTEEOy"
    "gupRB5r4ARCK+AZwgupTAgHwDwCK+AcgCCgK0QgghvgqAJngC/bEEgEqmL9KRrJhNeeW+CogkEIA"
    "8IWABChP8AEChvgkIArQ+LmW+CYQHSk82B4hhvgmEE/0tEEI4Jb4JhA9KUHTPCGG+CYQT/RcQQv1"
    "gnmm+C0QACG58QEPhvgvEJi/T/ABCVfgAfALAU/wAQkCKVfRlvgnEEXyVlIL9YJzATEBKwH7AvKI"
    "v5lGEgwC60ICihqG+CcgkbIBKTLQobsAIab4LRC0ITTgC/WCebnxAQ+Yv0/wAQk7KRTYPCGG+CYQ"
    "T/RcQSLgC/WCebnxAQ+Yv0/wAQkfKQ3THiGG+CYQT/S0QRPgZCGG+CYQACGm+C0Q3CEO4AAhhvgm"
    "ELQipvgtIAfgT/RIQQHgSPbIQab4LRAAIYb4LxAAIXF3xukFkU/wAQmG+CoAmvgBAADw8AAIMIr4"
    "AQCa+AMAlvgrEADwfwCB8P8BEOoBAjPQ0QdP8AEBhvgkEBHRlvgpMAv1gncBL4PqAgOIvzlGE0KG"
    "+CkwE9DIIqb4LSC0IhPgC/WCdwAihvgpIE/0jEOm+C0wAS+G+C8giL85RgbgT/SMQqb4LSAAIob4"
    "LyBP8AEJACLG6QUScneG+CsAmvgCAJr4AxDA80AQAfCAAYr4AxBIs5b4LBAxu5b4KBAL9YJyT/AB"
    "CQEqmL9KRksegfABB4b4KHAfRob4JJAcv2/wLQdv8F8DASlP8AABhvgtcE/wAAeG+C4wCL9v8DcH"
    "xukFIYb4L3Bxd4b4LABP8AAMmvgCAADw3wCK+AIAufEAD4b4I4AF0fFoq+sBASgpwPA7gUryMEHG"
    "+AywwvIBAbnxAA8KiEmICNFzfzO5s2kjuf8qmL//KUDyKoETCkXyVlcKCsXyVVcVRrLrUw84v10I"
    "ovsHdJYrmL8VRpb4ISCcQpi/HEalILH1gH8C+wDxOL8cRpb4IjAPCgoqA/sA8Di/ACeUQk/qECEo"
    "vydGCitP8AACOL8AIZ1ChvghcCi/KUa88QAPT/AAAIb4IhAH0TBpq+sAAJ8oT/AAAIi/ASC0aSNG"
    "ACwYvwEju+sEBUi/ASIT6gIFAdEAJLRhMn9iuXN/U+oJAxi/ASMDQytD2wcD0XNpACsA8MiAfbGk"
    "6wsAT/IqcaD2TRDP9v9xiEIp2AAnjfgKcI34CXCN4HNpe7Gr6wMDs/H/PwrclvgtcJb4LgCW+C8Q"
    "jfgKAI34CRB74AIqT/AAA3Nhb9ABKi/QACre0QAoT/AABxi/RiCN+AoAZCBn4AAgjfgIAA3xCwEN"
    "8QoCDfEJA/8gAq8Al//3Jvud+AgAgLFv818rQPL/ELv1gH9P8G4BKL+L6gALkSAL+wDwAesQJ0fg"
    "nfgLcETgmvgIIL4lmvgJMEL2rCSaQoi/E0ZP8pxSz/b/chP7BSJP8hEFwfL+BaL7BSUKRrHrFR84"
    "vyoJDis7Rpi/CkbRso9CmL8LRo34CiDD8WAFXyvtssXrxQUE+wX1T+qVQoi/ACKN+AkggLFFKU/w"
    "eACN+AkACthGII34CgAG4I34ChAAKBi/MCCN+AkAcH94sbB/nfgKQPmygUIL0fB/hEII0Z34CQCW"
    "+CAQiEIC0RbgnfgKQEryxHBI9ltcnfgJUMLyAAD5ssbyDQwAIyJGAJXgR7d3ASD0d4b4IFBwdwOw"
    "vejwj7Noq+sDA7P1L3+/9M+u9OcAAHC1hLBC8oEsAykERsbyFAwb0dKxCisY0xB4AygV0WZGACAN"
    "8QYBAL8TXAtUATAKKPrRDfEGBShG//dS/AMhCiMgRipGsEcEsHC9IEYEsL3ocEBgR2GzQrKg8YAD"
    "ACoaRli/wPGAAgEpAvsD8EjyAxLP9v9yAPsC8gDrEkCCsgCyT+qgEADr0jAA6wMCk7IC69MyCL9Q"
    "EBDxgA8B2gAgB+ABsn8pAd3/IALgb/B/AUhAwLJwR9DpAQIKYHBH"
)

# Fixed binary hooks & BLE/GATT/QoL patches (file_offset, expected_hex, replacement_hex, description)
FIXED_PATCHES = [
    (0x00c1d8, "b1231460",     "89661460",     "BLE SendInput -> ble_send_input_v4"),
    (0x00c480, "81221460",     "216e1460",     "USB SendInput -> usb_send_input_v4"),
    (0x097c94, "01f061f8",     "6ef0d4fa",     "Off-state Charging LED -> led_set_solid_v4"),
    (0x01acfa, "25f069f9",     "ebf07dfb",     "Battery poll Charging LED -> battery_poll_v4"),
    (0x018b7a, "fff795ff",     "edf077fc",     "Haptics set hook 1 -> haptics_set_v4 (USB rumble gain)"),
    (0x09f4b6, "79f7f7fa",     "66f0d9ff",     "Haptics set hook 2 -> haptics_set_v4 (USB rumble gain)"),
    (0x04144c, "21251460",     "e1641460",     "BLE rumble + Studio Control (0xA5/0xA6 0x5A) -> ble_rumble_v4"),
    (0x0294e8, "23f04003",     "23f00803",     "ADV_IND: keep 0x1812 HID UUID + Flags, strip TxPower"),
    (0x029468, "23f00203",     "dcf08bfe",     "SCAN_RSP: strip Flags, TxPower, duplicate Appearance"),
    (0x040f10, "fff7a6ff",     "c5f020f9",     "SCAN_RSP: set name 'Xbox Wireless Controller'"),
    (0x041034, "2846",         "2de0",         "GAP 0x2A00: skip -XXXX suffix"),
    (0x0410b0, "07631260",     "20611460",     "GAP 0x2A00: name -> 'Xbox Wireless Controller'"),
    (0x041144, "7760dcf77dfc", "00bfc5f014f8", "ADV_IND: omit name, add MS Mfr Data 06 FF 06 00 03 00 80"),
    (0x041c28, "1a651260",     "3c611460",     "DIS 0x2A29 Manufacturer -> 'Microsoft'"),
    (0x041ae4, "c4f81431",     "c4f054fb",     "DIS 0x2A24 Model Number -> '1914'"),
    (0x0cb22c, "08",           "0c",           "GATT 0x2A4C HID Control Point -> Write | WriteNoRsp"),
    (0x0cb31c, "0a",           "0e",           "GATT 0x2A4E Protocol Mode -> Read | Write | WriteNoRsp"),
    (0x0c40c8, "88130000",     "d0070000",     "KVS JoyEndDzMilli: 5.0% -> 2.0%"),
    (0x0c4008, "88130000",     "d0070000",     "KVS TrPullDzMilli: 5.0% -> 2.0%"),
    (0x0c41a8, "00000000",     "01000000",     "KVS SupportNoBat: 0 -> 1 (USB works without battery)"),
    (0x0c3f88, "01000000",     "00000000",     "KVS BugReportCombo: 1 -> 0"),
]

# Optional reconnect fixes (both enabled by default; Tesla needs suppress_service_changed=False)
CONNECT_ONLY_ADV_PATCH = (
    0x0412a2, "80f0dbf9", "c4f079ff",
    "Connect-only ADV/SCAN_RSP fix (Issue #2 by audioslayer)"
)

SUPPRESS_SERVICE_CHANGED_PATCHES = [
    (0x06db42, "45f09cfd", "00bf00bf", "gatt_send_srv_chg_ind: NOP GATTS_HandleValueIndication (PR #1)"),
    (0x06f04a, "44f018fb", "00bf00bf", "gatts_chk_pending_ind: NOP GATTS_HandleValueIndication (PR #1)"),
]


def apply_patch(fw: bytearray, off: int, expected: bytes, new: bytes, desc: str) -> None:
    actual = bytes(fw[off:off + len(expected)])
    if actual != expected:
        raise RuntimeError(
            f"Unexpected bytes at 0x{off:06x} ({desc}): got {actual.hex()}, expected {expected.hex()}"
        )
    fw[off:off + len(new)] = new


def patch_firmware_bytes(
    data: bytes,
    stick_dz: float = 6.0,
    trigger_dz: float = 2.5,
    connect_only_adv: bool = True,
    suppress_service_changed: bool = True,
) -> tuple[bytes, str]:
    """Patch unmodified v2.3-final.bin bytes and return (patched_bytes, sha256_hex)."""
    if not (1.0 <= stick_dz <= 25.0):
        raise ValueError("Stick deadzone must be between 1.0% and 25.0%")
    if not (0.5 <= trigger_dz <= 20.0):
        raise ValueError("Trigger deadzone must be between 0.5% and 20.0%")

    in_sha = hashlib.sha256(data).hexdigest()
    if in_sha != V23_FINAL_SHA256:
        raise ValueError(
            f"Input SHA-256 mismatch!\n"
            f"  Got     : {in_sha}\n"
            f"  Expected: {V23_FINAL_SHA256} (unmodified wxl0055 v2.3-final.bin)"
        )

    payload = base64.b64decode(PAYLOAD_B64)
    fw = bytearray(data)

    if fw[PAYLOAD_OFF:PAYLOAD_OFF + len(payload)] != b"\xff" * len(payload):
        raise RuntimeError("Target flash payload region is not empty (0xFF).")
    fw[PAYLOAD_OFF:PAYLOAD_OFF + len(payload)] = payload

    for off, exp_hex, new_hex, desc in FIXED_PATCHES:
        apply_patch(fw, off, bytes.fromhex(exp_hex), bytes.fromhex(new_hex), desc)

    if connect_only_adv:
        off, exp_hex, new_hex, desc = CONNECT_ONLY_ADV_PATCH
        apply_patch(fw, off, bytes.fromhex(exp_hex), bytes.fromhex(new_hex), desc)

    if suppress_service_changed:
        for off, exp_hex, new_hex, desc in SUPPRESS_SERVICE_CHANGED_PATCHES:
            apply_patch(fw, off, bytes.fromhex(exp_hex), bytes.fromhex(new_hex), desc)

    stick_milli = int(round(stick_dz * 1000))
    trig_milli = int(round(trigger_dz * 1000))
    trig_adj_milli = max(trig_milli + 1500, 4000)

    apply_patch(fw, 0x0c40a8, struct.pack("<I", 12500), struct.pack("<I", stick_milli),
                f"KVS JoyMidDzMilli -> {stick_dz:.1f}%")
    apply_patch(fw, 0x0c3fe8, struct.pack("<I", 10000), struct.pack("<I", trig_milli),
                f"KVS TrRestDzMilli -> {trigger_dz:.1f}%")
    apply_patch(fw, 0x0c4048, struct.pack("<I", 10000), struct.pack("<I", trig_adj_milli),
                f"KVS TrRestDzAdjMl -> {trig_adj_milli / 1000:.1f}%")

    out_bytes = bytes(fw)
    out_sha = hashlib.sha256(out_bytes).hexdigest()
    return out_bytes, out_sha


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Patch wxl0055 v2.3-final.bin into v2.3-xbox-v4.5-mod.bin (no compiler needed)."
    )
    parser.add_argument("input", help="Path to unmodified v2.3-final.bin")
    parser.add_argument("output", nargs="?", default="v2.3-xbox-v4.5-mod.bin", help="Output .bin path")
    parser.add_argument("--stick-dz", type=float, default=6.0,
                        help="Inner stick deadzone in percent (default: 6.0, stock: 12.5)")
    parser.add_argument("--trigger-dz", type=float, default=2.5,
                        help="Resting trigger deadzone in percent (default: 2.5, stock: 10.0)")
    parser.add_argument("--keep-service-changed", action="store_true",
                        help="Keep GATT Service Changed indications (use for Tesla; default suppresses for Android TV 12)")
    parser.add_argument("--no-connect-only-adv", action="store_true",
                        help="Disable connect-only ADV/SCAN_RSP fix (reverts to stock blank reconnect advertising)")
    args = parser.parse_args()

    with open(args.input, "rb") as f:
        data = f.read()

    connect_only_adv = not args.no_connect_only_adv
    suppress_srv_chg = not args.keep_service_changed

    try:
        out_bytes, out_sha = patch_firmware_bytes(
            data,
            stick_dz=args.stick_dz,
            trigger_dz=args.trigger_dz,
            connect_only_adv=connect_only_adv,
            suppress_service_changed=suppress_srv_chg,
        )
    except Exception as exc:
        sys.exit(f"Error: {exc}")

    with open(args.output, "wb") as f:
        f.write(out_bytes)

    print(f"Successfully patched: {args.output} ({len(out_bytes)} bytes)")
    print(f"  Stick inner deadzone    : {args.stick_dz:.1f}% (stock 12.5%)")
    print(f"  Trigger rest deadzone   : {args.trigger_dz:.1f}% (stock 10.0%)")
    print(f"  Connect-only ADV fix    : {'ON' if connect_only_adv else 'OFF'}")
    print(f"  Suppress Service Changed: {'ON (Android TV 12)' if suppress_srv_chg else 'OFF (Tesla mode)'}")
    print(f"  Output SHA-256          : {out_sha}")
    if args.stick_dz == 6.0 and args.trigger_dz == 2.5 and connect_only_adv:
        if suppress_srv_chg:
            assert out_sha == DEFAULT_OUT_SHA256, "Default output hash mismatch!"
            print("  Verified bit-exact match with reference v2.3-xbox-v4.5-mod.bin!")
        else:
            assert out_sha == TESLA_OUT_SHA256, "Tesla output hash mismatch!"
            print("  Verified bit-exact match with reference v4.5 Tesla build!")


if __name__ == "__main__":
    main()
