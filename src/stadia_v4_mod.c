#include <stdint.h>

/* Verified stock + v2.3-final firmware addresses (Thumb bit 0 = 1 for functions) */
#define FW_GET_MS_ADDR          0x600d3619u
#define FW_LED_SET_SOLID_ADDR   0x600d8d5bu
#define FW_BATT_UPDATE_ADDR     0x6007ffd1u
#define FW_HAPTICS_SET_ADDR     0x60058aa9u
#define V23_USB_SEND_INPUT_ADDR 0x60142281u
#define V23_BLE_SEND_INPUT_ADDR 0x601423b1u
#define V23_BLE_RUMBLE_ADDR     0x60142521u

#define LP5562_OBJ_ADDR         0x2000a7c4u
#define HAPTICS_MOTORS_ADDR     0x2001a430u
#define LED_CTRL_ADDR           0x2001f8fcu
#define LED_ANIM_CHARGING_ADDR  0x2001c800u
#define V4_STATE_ADDR           0x2002a9c0u /* 48 bytes: 0x2002a9c0..0x2002a9ef */
#define V4_BATT_CACHE_ADDR      0x2002a9f0u /* 16 bytes: 0x2002a9f0..0x2002a9ff */
#define V4_MAGIC                0x56344d4fu /* "V4MO" */
#define V4_BATT_MAGIC           0x42415454u /* "BATT" */

typedef uint32_t (*fw_get_ms_fn)(void);
typedef uint32_t (*fw_led_set_solid_fn)(void *lp5562, uint32_t r, uint32_t a, uint32_t b, uint32_t w);
typedef void     (*fw_batt_update_fn)(void *batt_srv);
typedef uint32_t (*fw_haptics_set_fn)(const uint8_t *buf, uint32_t len);
typedef uint32_t (*v23_usb_send_fn)(void *handle, uint32_t ep, const uint8_t *data, uint32_t len);
typedef struct {
    const uint8_t *data;
    uint32_t len;
} ble_out_report_t;

typedef uint32_t (*v23_ble_send_fn)(void *hid_srv, void *report_obj);
typedef uint32_t (*v23_ble_rumble_fn)(void *ctx, const ble_out_report_t *rep);

typedef const uint8_t *(*report_get_fn)(void *self, uint32_t *out_len);

typedef struct {
    const report_get_fn *vtable;
    const uint8_t *buf;
    uint32_t len;
} proxy_report_t;

/* 48-byte state block at 0x2002a9c0..0x2002a9ef */
typedef struct {
    uint32_t magic;
    uint32_t last_input_ms;
    uint32_t connect_ms;
    uint32_t last_led_ms;
    uint32_t asst_down_ms;
    uint32_t feedback_until_ms;
    uint32_t batt_until_ms;
    uint8_t  led_mode;         /* 0=StandardWhite, 1=Rumble+Trig, 2=RumbleOnly, 3=StealthOff */
    uint8_t  led_initialized;
    uint8_t  last_r;
    uint8_t  last_a;
    uint8_t  last_w;
    uint8_t  env_r;
    uint8_t  env_a;
    uint8_t  asst_prev;
    uint8_t  asst_moved;
    uint8_t  combo_prev;
    uint8_t  rumble_gain;      /* 0..100 percent global rumble gain (default 100) */
    uint8_t  stick_curve;      /* 0=Linear, 1=Smooth (50/50), 2=Aggressive (Quadratic) */
    uint8_t  nintendo_swap;    /* 0=Xbox (A/B/X/Y), 1=Nintendo (B/A/Y/X) */
    uint8_t  turbo_mask;       /* Bitmask over rep[3] & 0x7e (A/B/X/Y/LB/RB) */
    uint8_t  prev_combo_dpad;
    uint8_t  prev_combo_btns;
    uint8_t  prev_combo_menu;
    uint8_t  fb_r;
    uint8_t  fb_a;
    uint8_t  fb_w;
} v4_state_t;

_Static_assert(sizeof(v4_state_t) == 48u, "v4_state_t must remain 48 bytes");

/* 16-byte battery cache at 0x2002a9f0..0x2002a9ff (populated by battery_poll_v4 at boot & every poll) */
typedef struct {
    uint32_t magic;
    uint32_t batt_srv;         /* Live battery_service* passed to 0x6007ffd0 */
    uint16_t soc;              /* Last read BQ2742x StateOfCharge (0..100, or 0xFFFF) */
    uint16_t pad;
    uint32_t chg;              /* Last read USB charge state (0=none, 1/2=charging, 3=full) */
} v4_batt_cache_t;

static inline uint32_t fw_get_ms(void) {
    return ((fw_get_ms_fn)FW_GET_MS_ADDR)();
}

static inline void fw_led_set_solid(uint8_t r, uint8_t a, uint8_t w) {
    ((fw_led_set_solid_fn)FW_LED_SET_SOLID_ADDR)((void *)LP5562_OBJ_ADDR, r, a, 0u, w);
}

/*
 * Map live BQ2742x battery percentage (0..100%) to Stadia's R/Amber/White LP5562 ring:
 *   75-100% (or Full) : Crisp White
 *   40-74%            : Warm White / Light Amber
 *   15-39%            : Pure Orange / Amber
 *   0-14%             : Vivid Red
 */
static void v4_battery_color(uint32_t scale, uint8_t *out_r, uint8_t *out_a, uint8_t *out_w, uint8_t *is_low) {
    const volatile v4_batt_cache_t *bc = (const volatile v4_batt_cache_t *)V4_BATT_CACHE_ADDR;
    uint16_t soc = 0xffffu;
    uint32_t chg = 0u;
    if (bc->magic == V4_BATT_MAGIC && bc->batt_srv != 0u) {
        const volatile uint8_t *srv = (const volatile uint8_t *)bc->batt_srv;
        soc = *(const volatile uint16_t *)(srv + 0x180u);
        chg = *(const volatile uint32_t *)(srv + 0x184u);
    }

    uint32_t r = 0u, a = 0u, w = 0u;
    uint8_t low = 0u;

    if (chg == 3u || soc == 0xffffu || soc >= 75u) {
        w = 255u;
    } else if (soc >= 40u) {
        a = 180u;
        w = 140u;
    } else if (soc >= 15u) {
        r = 55u;
        a = 255u;
    } else {
        r = 255u;
        low = 1u;
    }

    *out_r = (uint8_t)((r * scale) / 255u);
    *out_a = (uint8_t)((a * scale) / 255u);
    *out_w = (uint8_t)((w * scale) / 255u);
    if (is_low) {
        *is_low = low;
    }
}

/* True only when controller is OFF & charging (no active input reports) */
static uint8_t v4_no_active_input(void) {
    const volatile v4_state_t *st = (const volatile v4_state_t *)V4_STATE_ADDR;
    if (st->magic == V4_MAGIC && (fw_get_ms() - st->last_input_ms) < 3000u) {
        return 0u;
    }
    return 1u;
}

static uint8_t v4_is_off_charging(void) {
    if (!v4_no_active_input()) {
        return 0u;
    }
    uint32_t prio = *(const volatile uint32_t *)(LED_CTRL_ADDR + 0x94u);
    if (prio < 16u) {
        uint32_t cur_anim = *(const volatile uint32_t *)(LED_CTRL_ADDR + 0x9cu + (prio << 4));
        if (cur_anim == LED_ANIM_CHARGING_ADDR) {
            return 1u;
        }
    }
    return 0u;
}

static v4_state_t *get_state(uint32_t now) {
    v4_state_t *st = (v4_state_t *)V4_STATE_ADDR;
    if (st->magic != V4_MAGIC) {
        uint8_t *p = (uint8_t *)st;
        for (uint32_t i = 0; i < sizeof(v4_state_t); i++) {
            p[i] = 0u;
        }
        st->magic = V4_MAGIC;
        st->connect_ms = now;
        st->last_input_ms = now;
        st->last_r = 0xffu;
        st->last_a = 0xffu;
        st->last_w = 0xffu;
        st->rumble_gain = 100u;
        st->prev_combo_dpad = 8u;
    }
    return st;
}

static void v4_trigger_fb(v4_state_t *st, uint32_t now, uint8_t r, uint8_t a, uint8_t w) {
    st->fb_r = r;
    st->fb_a = a;
    st->fb_w = w;
    st->feedback_until_ms = now + 260u;
    if (st->feedback_until_ms == 0u) {
        st->feedback_until_ms = 1u;
    }
    st->batt_until_ms = 0u;
    st->led_initialized = 0u;
}

/* Integer-only stick sensitivity curve (0=Linear, 1=Smooth 50/50 quadratic, 2=Aggressive quadratic) */
static uint8_t v4_apply_curve(uint8_t raw, uint8_t mode) {
    if (mode == 0u) {
        return raw;
    }
    int32_t d = (int32_t)raw - 128;
    int32_t ad = (d < 0) ? -d : d;
    int32_t q = (d * ad) / 127;
    int32_t out = (mode == 1u) ? ((d + q) / 2) : q;
    int32_t v = 128 + out;
    if (v < 0) {
        return 0u;
    }
    if (v > 255) {
        return 255u;
    }
    return (uint8_t)v;
}

/*
 * Runs on every input report inside FreeRTOS input_task (safe for mutex-locked I2C):
 *  1) Capture + Assistant combo = Show live battery level color for 2.5s (without triggering Share or LED mode cycle)
 *  2) Assistant Hold = Sniper Mode (50% right-stick precision); Short Tap (<280ms) = Cycle LED mode
 *  3) Smooth 25Hz Rumble + Trigger Reactive LP5562 LED ring (reads live motors from 0x2001a430)
 */
static void v4_on_input_tick(uint8_t rep[10]) {
    uint32_t now = fw_get_ms();
    v4_state_t *st = get_state(now);

    /* Detect fresh connect / reconnect after >1.5s input gap so native connect fade can finish */
    if ((now - st->last_input_ms) > 1500u) {
        st->connect_ms = now;
        st->led_initialized = 0u;
        st->asst_prev = 0u;
        st->asst_moved = 0u;
        st->combo_prev = 0u;
        st->batt_until_ms = 0u;
        st->prev_combo_dpad = 8u;
        st->prev_combo_btns = 0u;
        st->prev_combo_menu = 0u;
    }
    st->last_input_ms = now;

    /* 1. Capture (bit 0) + Assistant (bit 1) = Live Battery Color Check (2.5s) */
    uint8_t cap   = (rep[2] & 0x01u) ? 1u : 0u;
    uint8_t asst  = (rep[2] & 0x02u) ? 1u : 0u;
    uint8_t combo = (cap && asst) ? 1u : 0u;
    uint8_t force_led = 0u;

    if (combo) {
        /* Suppress Xbox Share while combo is held and prevent Assistant release from cycling LED modes */
        rep[2] &= (uint8_t)~0x01u;
        st->asst_moved = 1u;
        if (!st->combo_prev) {
            st->batt_until_ms = now + 2500u;
            if (st->batt_until_ms == 0u) {
                st->batt_until_ms = 1u;
            }
            force_led = 1u;
        }
    }
    st->combo_prev = combo;

    /* 2. Assistant button (rep[2] bit 1): Hold = Sniper Mode, Short Tap = Cycle LED Mode */
    if (asst && !st->asst_prev) {
        st->asst_down_ms = now;
        st->asst_moved = combo ? 1u : 0u;
    }

    if (asst && !combo) {
        int32_t dx = (int32_t)rep[6] - 128;
        int32_t dy = (int32_t)rep[7] - 128;
        if (dx < -28 || dx > 28 || dy < -28 || dy > 28) {
            st->asst_moved = 1u;
        }
        /* Halve right-stick sensitivity cleanly around center 128 (Sniper Mode) */
        rep[6] = (uint8_t)(128 + (dx / 2));
        rep[7] = (uint8_t)(128 + (dy / 2));

        /* Assistant + D-Pad: Up/Down = Rumble Intensity, Left/Right = Stick Curve */
        uint8_t dpad = rep[1] & 0x0fu;
        if (dpad != 8u && dpad != st->prev_combo_dpad) {
            st->asst_moved = 1u;
            force_led = 1u;
            if (dpad == 0u) {
                /* D-Pad Up: louder rumble (step 0 -> 30 -> 60 -> 100) */
                if (st->rumble_gain < 30u)      { st->rumble_gain = 30u;  v4_trigger_fb(st, now, 0u, 90u, 0u);  }
                else if (st->rumble_gain < 60u) { st->rumble_gain = 60u;  v4_trigger_fb(st, now, 0u, 220u, 0u); }
                else                            { st->rumble_gain = 100u; v4_trigger_fb(st, now, 0u, 0u, 220u); }
            } else if (dpad == 4u) {
                /* D-Pad Down: quieter/off rumble (step 100 -> 60 -> 30 -> 0) */
                if (st->rumble_gain > 60u)      { st->rumble_gain = 60u;  v4_trigger_fb(st, now, 0u, 220u, 0u); }
                else if (st->rumble_gain > 30u) { st->rumble_gain = 30u;  v4_trigger_fb(st, now, 0u, 90u, 0u);  }
                else                            { st->rumble_gain = 0u;   v4_trigger_fb(st, now, 180u, 0u, 0u); }
            } else if (dpad == 6u || dpad == 2u) {
                /* D-Pad Left/Right: cycle stick curve (Linear -> Smooth -> Aggressive) */
                st->stick_curve = (uint8_t)((st->stick_curve + 1u) % 3u);
                switch (st->stick_curve) {
                    case 0u: v4_trigger_fb(st, now, 0u, 0u, 180u);   break;
                    case 1u: v4_trigger_fb(st, now, 0u, 200u, 0u);   break;
                    default: v4_trigger_fb(st, now, 200u, 140u, 0u); break;
                }
            }
        }
        st->prev_combo_dpad = dpad;
        if (dpad != 8u) {
            rep[1] = (uint8_t)(rep[1] & 0xf0u) | 8u;
        }

        /* Assistant + A/B/X/Y/LB/RB: toggle Hardware Turbo; Assistant + L3/R3 (0x01): clear all */
        uint8_t cur_btns = rep[3] & 0x7fu;
        uint8_t rising_btns = (uint8_t)(cur_btns & (uint8_t)~st->prev_combo_btns);
        if (rising_btns != 0u) {
            st->asst_moved = 1u;
            force_led = 1u;
            if (rising_btns & 0x01u) {
                st->turbo_mask = 0u;
                v4_trigger_fb(st, now, 0u, 70u, 0u);
            } else {
                uint8_t face = rising_btns & 0x7eu;
                st->turbo_mask ^= face;
                if (st->turbo_mask & face) {
                    v4_trigger_fb(st, now, 200u, 0u, 180u);
                } else {
                    v4_trigger_fb(st, now, 0u, 70u, 0u);
                }
            }
        }
        st->prev_combo_btns = cur_btns;
        rep[3] &= (uint8_t)~0x7fu;

        /* Assistant + Menu (≡): toggle Xbox <-> Nintendo A/B & X/Y layout swap */
        uint8_t cur_menu = (rep[2] & 0x20u) ? 1u : 0u;
        if (cur_menu && !st->prev_combo_menu) {
            st->nintendo_swap ^= 1u;
            st->asst_moved = 1u;
            force_led = 1u;
            if (st->nintendo_swap) {
                v4_trigger_fb(st, now, 210u, 160u, 0u);
            } else {
                v4_trigger_fb(st, now, 0u, 0u, 200u);
            }
        }
        st->prev_combo_menu = cur_menu;
        rep[2] &= (uint8_t)~0x20u;
    } else if (!asst && st->asst_prev) {
        uint32_t held_ms = now - st->asst_down_ms;
        if (held_ms < 280u && !st->asst_moved) {
            st->led_mode = (uint8_t)((st->led_mode + 1u) & 3u);
            switch (st->led_mode) {
                case 0u: v4_trigger_fb(st, now, 0u, 0u, 180u);   break; /* Standard White */
                case 1u: v4_trigger_fb(st, now, 210u, 210u, 0u); break; /* Rumble+Trigger */
                case 2u: v4_trigger_fb(st, now, 220u, 0u, 0u);   break; /* Rumble-Only */
                default: v4_trigger_fb(st, now, 0u, 64u, 0u);    break; /* Stealth Off */
            }
            force_led = 1u;
        }
    }
    if (!asst) {
        st->prev_combo_dpad = 8u;
        st->prev_combo_btns = 0u;
        st->prev_combo_menu = 0u;

        /* Active gameplay transforms: Stick Curve, Layout Swap, Hardware Turbo */
        if (st->stick_curve != 0u) {
            rep[4] = v4_apply_curve(rep[4], st->stick_curve);
            rep[5] = v4_apply_curve(rep[5], st->stick_curve);
            rep[6] = v4_apply_curve(rep[6], st->stick_curve);
            rep[7] = v4_apply_curve(rep[7], st->stick_curve);
        }
        if (st->nintendo_swap) {
            uint8_t b = rep[3];
            uint8_t swapped = b & (uint8_t)~0x78u;
            if (b & 0x40u) swapped |= 0x20u; /* A -> B */
            if (b & 0x20u) swapped |= 0x40u; /* B -> A */
            if (b & 0x10u) swapped |= 0x08u; /* X -> Y */
            if (b & 0x08u) swapped |= 0x10u; /* Y -> X */
            rep[3] = swapped;
        }
        if (st->turbo_mask != 0u && ((now >> 5) & 1u) != 0u) {
            rep[3] &= (uint8_t)~st->turbo_mask;
        }
    }
    st->asst_prev = asst;

    /* 3. Rate-limited 25Hz (40ms) LP5562 LED update */
    if (!force_led && (now - st->last_led_ms) < 40u) {
        return;
    }
    st->last_led_ms = now;

    /* Live motor values written by 0x60058aa8 (covers BOTH BLE and USB rumble!) */
    const volatile uint16_t *live_motors = (const volatile uint16_t *)HAPTICS_MOTORS_ADDR;
    uint32_t m_left  = (uint32_t)(live_motors[0] >> 8);  /* 0..255 heavy motor */
    uint32_t m_right = (uint32_t)(live_motors[1] >> 8);  /* 0..255 crisp motor */

    /* Wait 700ms after connect before taking over idle LED (unless rumble, battery check, or mode switch occurs) */
    if (!force_led && !st->led_initialized && st->batt_until_ms == 0u &&
        m_left == 0u && m_right == 0u && (now - st->connect_ms) < 700u) {
        return;
    }

    /* Compute rumble target colors: heavy Left -> vivid Red, crisp Right -> bright Amber */
    uint32_t targ_r = m_left;
    uint32_t targ_a = m_right;
    if (m_left > 150u) {
        uint32_t boost_a = m_left >> 1;
        if (boost_a > targ_a) targ_a = boost_a;
    }
    if (m_right > 0u) {
        uint32_t bleed_r = m_right / 3u;
        if (bleed_r > targ_r) targ_r = bleed_r;
    }

    /* Instant attack, smooth exponential decay (~200ms tail) */
    if (targ_r >= st->env_r) {
        st->env_r = (uint8_t)targ_r;
    } else {
        uint32_t dec = ((uint32_t)st->env_r * 165u) >> 8;
        st->env_r = (dec < 6u) ? 0u : (uint8_t)dec;
    }
    if (targ_a >= st->env_a) {
        st->env_a = (uint8_t)targ_a;
    } else {
        uint32_t dec = ((uint32_t)st->env_a * 165u) >> 8;
        st->env_a = (dec < 6u) ? 0u : (uint8_t)dec;
    }

    uint8_t out_r = 0u, out_a = 0u, out_w = 0u;
    uint8_t sniper_vis = (asst && !combo && (now - st->asst_down_ms) >= 160u) ? 1u : 0u;
    uint8_t batt_vis = (st->batt_until_ms != 0u && (int32_t)(now - st->batt_until_ms) < 0) ? 1u : 0u;
    if (!batt_vis) {
        st->batt_until_ms = 0u;
    }

    /* In Mode 0 (Standard-Licht) on fresh boot/connect, leave Google's native white untouched until interacted with */
    if (st->led_mode == 0u && !st->led_initialized && !force_led && !sniper_vis && !batt_vis && st->feedback_until_ms == 0u) {
        return;
    }

    if (batt_vis) {
        /* 2.5s Battery level color readout with brief 120ms dark start/end blink so White is unmistakable in Mode 0 */
        uint32_t rem = st->batt_until_ms - now;
        if (rem > 2380u || rem < 120u) {
            out_r = 0u; out_a = 0u; out_w = 0u;
        } else {
            uint8_t is_low = 0u;
            v4_battery_color(255u, &out_r, &out_a, &out_w, &is_low);
            if (is_low) {
                uint32_t phase = now & 511u;
                uint32_t tri = (phase < 256u) ? phase : (511u - phase);
                out_r = (uint8_t)(110u + ((tri * 145u) >> 8));
            }
        }
    } else if (st->feedback_until_ms != 0u && (int32_t)(now - st->feedback_until_ms) < 0) {
        /* Brief 260ms visual confirmation for LED mode / feature toggles */
        out_r = st->fb_r;
        out_a = st->fb_a;
        out_w = st->fb_w;
    } else {
        st->feedback_until_ms = 0u;
        switch (st->led_mode) {
            case 0u:
                /* Mode 0 (Default on power-on): Matches Google's normal steady white (W=100) */
                out_r = 0u;
                out_a = sniper_vis ? 70u : 0u;
                out_w = 100u;
                break;
            case 1u: {
                /* Mode 1: Rumble + Trigger Reactive with subtle warm-white idle */
                uint32_t trig = (rep[8] > rep[9]) ? rep[8] : rep[9];
                uint32_t trig_a = 0u;
                if (trig > 14u) {
                    trig_a = ((trig - 14u) * 190u) / 241u;
                }
                out_r = st->env_r;
                out_a = (st->env_a > trig_a) ? st->env_a : (uint8_t)trig_a;
                uint32_t act = (out_r > out_a) ? out_r : out_a;
                /* Dim idle white cleanly so Red/Orange stay rich and saturated */
                out_w = (act >= 96u) ? 0u : (uint8_t)((28u * (96u - act)) / 96u);
                if (sniper_vis) {
                    if (out_w < 120u) out_w = 120u;
                    if (out_a < 70u)  out_a = 70u;
                }
                break;
            }
            case 2u:
                /* Mode 2: Rumble-Only (Dark room: OFF when idle, flashes Red/Amber on rumble) */
                out_r = st->env_r;
                out_a = st->env_a;
                out_w = sniper_vis ? 48u : 0u;
                break;
            default:
                /* Mode 3: Stealth / Completely OFF */
                out_r = 0u;
                out_a = 0u;
                out_w = 0u;
                break;
        }
    }

    if (!st->led_initialized || out_r != st->last_r || out_a != st->last_a || out_w != st->last_w) {
        fw_led_set_solid(out_r, out_a, out_w);
        st->last_r = out_r;
        st->last_a = out_a;
        st->last_w = out_w;
        st->led_initialized = 1u;
    }
}

/* Hook at 0x600d7c94 (replacing bl 0x600d8d5a): tint stock Charging LED immediately by battery % */
uint32_t led_set_solid_v4(void *lp5562, uint32_t r, uint32_t a, uint32_t b, uint32_t w) {
    const volatile v4_batt_cache_t *bc = (const volatile v4_batt_cache_t *)V4_BATT_CACHE_ADDR;
    uint8_t is_stock_charge_orange = (r == 0u && a == 100u && b == 0u && w == 0u &&
                                      bc->magic == V4_BATT_MAGIC && bc->chg != 0u && v4_no_active_input()) ? 1u : 0u;
    if ((r | a | w) != 0u && (is_stock_charge_orange || v4_is_off_charging())) {
        uint8_t cr = 0u, ca = 0u, cw = 0u;
        v4_battery_color(120u, &cr, &ca, &cw, (uint8_t *)0);
        r = cr;
        a = ca;
        b = 0u;
        w = cw;
    }
    return ((fw_led_set_solid_fn)FW_LED_SET_SOLID_ADDR)(lp5562, r, a, b, w);
}

/* Hook at 0x6005acfa (replacing bl 0x6007ffd0): capture live battery_service* & refresh off-state charging LED */
void battery_poll_v4(void *batt_srv) {
    ((fw_batt_update_fn)FW_BATT_UPDATE_ADDR)(batt_srv);
    if (batt_srv) {
        volatile v4_batt_cache_t *bc = (volatile v4_batt_cache_t *)V4_BATT_CACHE_ADDR;
        const volatile uint8_t *srv = (const volatile uint8_t *)batt_srv;
        bc->batt_srv = (uint32_t)batt_srv;
        bc->soc = *(const volatile uint16_t *)(srv + 0x180u);
        bc->chg = *(const volatile uint32_t *)(srv + 0x184u);
        bc->magic = V4_BATT_MAGIC;
    }
    if (v4_is_off_charging()) {
        uint8_t cr = 0u, ca = 0u, cw = 0u;
        v4_battery_color(120u, &cr, &ca, &cw, (uint8_t *)0);
        fw_led_set_solid(cr, ca, cw);
    }
}

/* Hook at 0x60058b7a & 0x600df4b6 (replacing bl 0x60058aa8): scale USB rumble motor intensity */
uint32_t haptics_set_v4(const uint8_t *buf, uint32_t len) {
    if (buf && len >= 4u) {
        const volatile v4_state_t *st = (const volatile v4_state_t *)V4_STATE_ADDR;
        if (st->magic == V4_MAGIC && st->rumble_gain < 100u) {
            uint32_t gain = st->rumble_gain;
            uint32_t m_left  = (uint32_t)buf[0] | ((uint32_t)buf[1] << 8);
            uint32_t m_right = (uint32_t)buf[2] | ((uint32_t)buf[3] << 8);
            m_left  = (m_left  * gain) / 100u;
            m_right = (m_right * gain) / 100u;
            uint8_t scaled[4];
            scaled[0] = (uint8_t)(m_left & 0xffu);
            scaled[1] = (uint8_t)((m_left >> 8) & 0xffu);
            scaled[2] = (uint8_t)(m_right & 0xffu);
            scaled[3] = (uint8_t)((m_right >> 8) & 0xffu);
            return ((fw_haptics_set_fn)FW_HAPTICS_SET_ADDR)(scaled, len);
        }
    }
    return ((fw_haptics_set_fn)FW_HAPTICS_SET_ADDR)(buf, len);
}

/*
 * Hook at 0x6008144c (replacing fn ptr 0x60142521):
 *   1) 0xA5 0x5A [ledMode] [rumbleGain 0..100] [stickCurve 0..2] [layoutSwap 0..1] [turboMask|0xFF=keep] [xor^0x5A]
 *      -> Updates live firmware settings from Stadia Studio TV app over standard Xbox BLE 0x2A4D output report!
 *   2) 0xA6 0x5A [0] [left 0..100] [right 0..100] [0] [0] [xor^0x5A]
 *      -> Direct dual-motor test pulse bypassing rumble_gain so Studio Rumble Test works at any gain setting.
 *   3) Normal Xbox BLE rumble (8 bytes): scales left/right motors by st->rumble_gain / 100.
 */
uint32_t ble_rumble_v4(void *ctx, const ble_out_report_t *rep) {
    if (rep && rep->data && rep->len == 8u) {
        const uint8_t *d = rep->data;
        if (d[1] == 0x5au && (d[0] == 0xa5u || d[0] == 0xa6u)) {
            uint8_t csum = (uint8_t)(d[2] ^ d[3] ^ d[4] ^ d[5] ^ d[6] ^ 0x5au);
            if (csum == d[7]) {
                if (d[0] == 0xa5u) {
                    uint32_t now = fw_get_ms();
                    v4_state_t *st = get_state(now);
                    if (d[2] <= 3u)   st->led_mode      = d[2];
                    if (d[3] <= 100u) st->rumble_gain   = d[3];
                    if (d[4] <= 2u)   st->stick_curve   = d[4];
                    if (d[5] <= 1u)   st->nintendo_swap = d[5];
                    if (d[6] != 0xffu) st->turbo_mask   = (uint8_t)(d[6] & 0x7eu);
                    v4_trigger_fb(st, now, 0u, 140u, 200u);
                    return 0u;
                } else {
                    uint8_t l = (d[3] > 100u) ? 100u : d[3];
                    uint8_t r = (d[4] > 100u) ? 100u : d[4];
                    uint8_t pulse[8] = { 0x03u, 0u, 0u, l, r, 0xffu, 0u, 0u };
                    ble_out_report_t proxy = { pulse, 8u };
                    return ((v23_ble_rumble_fn)V23_BLE_RUMBLE_ADDR)(ctx, &proxy);
                }
            }
        }
        const volatile v4_state_t *st = (const volatile v4_state_t *)V4_STATE_ADDR;
        if (st->magic == V4_MAGIC && st->rumble_gain < 100u) {
            uint32_t gain = st->rumble_gain;
            uint8_t scaled[8];
            for (uint32_t i = 0; i < 8u; i++) {
                scaled[i] = d[i];
            }
            scaled[3] = (uint8_t)(((uint32_t)d[3] * gain) / 100u);
            scaled[4] = (uint8_t)(((uint32_t)d[4] * gain) / 100u);
            ble_out_report_t proxy = { scaled, 8u };
            return ((v23_ble_rumble_fn)V23_BLE_RUMBLE_ADDR)(ctx, &proxy);
        }
    }
    return ((v23_ble_rumble_fn)V23_BLE_RUMBLE_ADDR)(ctx, rep);
}

/* Stack proxy vtable callback for reusing v2.3-final's exact BLE Xbox report packer */
static const uint8_t *proxy_get_data(void *self, uint32_t *out_len) {
    proxy_report_t *p = (proxy_report_t *)self;
    *out_len = p->len;
    return p->buf;
}

static const report_get_fn proxy_vtable[1] = { proxy_get_data };

#define STOCK_BLE_SEND_INPUT_ADDR 0x60081551u

/* Hook replacing 0x601423b1 / 0x60081551 at 0x00c1d8 (BLE Input Report) */
uint32_t ble_send_input_v4(void *hid_srv, void *orig_report_obj) {
    if (!orig_report_obj) {
        return 13u;
    }
    const report_get_fn *vt = *(const report_get_fn *const *)orig_report_obj;
    uint32_t len = 0u;
    const uint8_t *raw = vt[0](orig_report_obj, &len);
    if (!raw || len < 10u || raw[0] != 3u) {
#ifdef STADIA_BLE_MODE
        return ((v23_ble_send_fn)STOCK_BLE_SEND_INPUT_ADDR)(hid_srv, orig_report_obj);
#else
        return 13u;
#endif
    }

    uint8_t rep[10];
    for (uint32_t i = 0; i < 10u; i++) {
        rep[i] = raw[i];
    }

    v4_on_input_tick(rep);

    proxy_report_t proxy;
    proxy.vtable = proxy_vtable;
    proxy.buf = rep;
    proxy.len = 10u;
#ifdef STADIA_BLE_MODE
    return ((v23_ble_send_fn)STOCK_BLE_SEND_INPUT_ADDR)(hid_srv, &proxy);
#else
    return ((v23_ble_send_fn)V23_BLE_SEND_INPUT_ADDR)(hid_srv, &proxy);
#endif
}

/* Hook replacing 0x60142281 at 0x00c480 (USB Input Report) */
uint32_t usb_send_input_v4(void *handle, uint32_t ep, const uint8_t *data, uint32_t len) {
    if (ep == 3u && data && len >= 10u && data[0] == 3u) {
        uint8_t rep[10];
        for (uint32_t i = 0; i < 10u; i++) {
            rep[i] = data[i];
        }
        v4_on_input_tick(rep);
        return ((v23_usb_send_fn)V23_USB_SEND_INPUT_ADDR)(handle, ep, rep, 10u);
    }
    return ((v23_usb_send_fn)V23_USB_SEND_INPUT_ADDR)(handle, ep, data, len);
}
