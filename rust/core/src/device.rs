//! Phone makers' own settings that OmniLand needs.
//!
//! Many makers (Xiaomi, OPPO, vivo, Huawei, Transsion, ...) stop apps in the
//! background unless the user allows them in the maker's own "autostart" or
//! "background" screen, on top of Android's battery optimisation. Such a stopped
//! island also loses its accessibility service until it is switched on again.
//!
//! Operations (`args` → answer):
//! - `device.background` `{manufacturer, brand}` → `{maker, screens:[{package,
//!   class}]}`: the maker's name for the settings row and the screens that let
//!   OmniLand keep running, most likely first. Java opens the first one the phone
//!   has; with none, the row is left out (Pixel, Motorola, Nothing, Pixel-based
//!   ROMs only need battery optimisation off).

use crate::args;
use serde_json::{json, Value};

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "background" => {
            let (maker, screens) = background(args::str(a, "manufacturer"), args::str(a, "brand"));
            json!({
                "maker": maker,
                "screens": screens
                    .iter()
                    .map(|(p, c)| json!({ "package": p, "class": c }))
                    .collect::<Vec<_>>(),
            })
        }
        _ => return None,
    })
}

type Screen = (&'static str, &'static str);

const XIAOMI: &[Screen] = &[(
    "com.miui.securitycenter",
    "com.miui.permcenter.autostart.AutoStartManagementActivity",
)];

const OPPO: &[Screen] = &[
    (
        "com.coloros.safecenter",
        "com.coloros.safecenter.permission.startup.StartupAppListActivity",
    ),
    (
        "com.coloros.safecenter",
        "com.coloros.safecenter.startupapp.StartupAppListActivity",
    ),
    (
        "com.oplus.safecenter",
        "com.oplus.safecenter.permission.startup.StartupAppListActivity",
    ),
    (
        "com.oppo.safe",
        "com.oppo.safe.permission.startup.StartupAppListActivity",
    ),
];

const ONEPLUS: &[Screen] = &[(
    "com.oneplus.security",
    "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
)];

/// Newer OnePlus phones run ColorOS's screens, older ones their own.
const ONEPLUS_ALL: &[Screen] = &[ONEPLUS[0], OPPO[0], OPPO[1], OPPO[2]];

const VIVO: &[Screen] = &[
    (
        "com.vivo.permissionmanager",
        "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
    ),
    (
        "com.iqoo.secure",
        "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
    ),
    (
        "com.iqoo.secure",
        "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
    ),
];

const HUAWEI: &[Screen] = &[
    (
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    ),
    (
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
    ),
    (
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.optimize.process.ProtectActivity",
    ),
];

const HONOR: &[Screen] = &[
    (
        "com.hihonor.systemmanager",
        "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    ),
    (
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    ),
];

const TRANSSION: &[Screen] = &[(
    "com.transsion.phonemaster",
    "com.cyin.himgr.autostart.AutoStartActivity",
)];

const ASUS: &[Screen] = &[
    (
        "com.asus.mobilemanager",
        "com.asus.mobilemanager.autostart.AutoStartActivity",
    ),
    (
        "com.asus.mobilemanager",
        "com.asus.mobilemanager.entry.FunctionActivity",
    ),
];

const SAMSUNG: &[Screen] = &[(
    "com.samsung.android.lool",
    "com.samsung.android.sm.battery.ui.BatteryActivity",
)];

const LETV: &[Screen] = &[(
    "com.letv.android.letvsafe",
    "com.letv.android.letvsafe.AutobootManageActivity",
)];

const NOKIA: &[Screen] = &[(
    "com.evenwell.powersaving.g3",
    "com.evenwell.powersaving.g3.exception.PowerSaverExceptionActivity",
)];

/// The maker's display name and its background screens, from `Build.MANUFACTURER`
/// and `Build.BRAND` (either may be the one that names the maker).
pub fn background(manufacturer: &str, brand: &str) -> (&'static str, &'static [Screen]) {
    let m = format!("{} {}", manufacturer, brand).to_lowercase();
    let has = |w: &[&str]| w.iter().any(|x| m.contains(x));
    // OnePlus first: newer OnePlus phones run ColorOS's screens, older ones their own.
    if has(&["oneplus"]) {
        return ("OnePlus", ONEPLUS_ALL);
    }
    if has(&["xiaomi", "redmi", "poco"]) {
        ("Xiaomi", XIAOMI)
    } else if has(&["oppo", "realme"]) {
        ("OPPO / realme", OPPO)
    } else if has(&["vivo", "iqoo"]) {
        ("vivo", VIVO)
    } else if has(&["honor"]) {
        ("Honor", HONOR)
    } else if has(&["huawei"]) {
        ("Huawei", HUAWEI)
    } else if has(&["infinix", "tecno", "itel", "transsion"]) {
        ("Infinix / Tecno / itel", TRANSSION)
    } else if has(&["asus"]) {
        ("ASUS", ASUS)
    } else if has(&["samsung"]) {
        ("Samsung", SAMSUNG)
    } else if has(&["letv", "leeco"]) {
        ("LeEco", LETV)
    } else if has(&["hmd", "nokia"]) {
        ("Nokia", NOKIA)
    } else {
        ("", &[])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn makers() {
        assert_eq!(background("Xiaomi", "Redmi").0, "Xiaomi");
        assert_eq!(background("Xiaomi", "POCO").1, XIAOMI);
        assert_eq!(background("OPPO", "OPPO").0, "OPPO / realme");
        assert_eq!(background("realme", "realme").1, OPPO);
        assert_eq!(background("vivo", "iQOO").1, VIVO);
        assert_eq!(background("HUAWEI", "HUAWEI").1, HUAWEI);
        assert_eq!(background("HONOR", "HONOR").1, HONOR);
        assert_eq!(
            background("INFINIX MOBILITY LIMITED", "Infinix").1,
            TRANSSION
        );
        assert_eq!(background("TECNO MOBILE LIMITED", "TECNO").1, TRANSSION);
        assert_eq!(background("asus", "asus").1, ASUS);
        assert_eq!(background("samsung", "samsung").1, SAMSUNG);
        assert_eq!(background("HMD Global", "Nokia").1, NOKIA);
        let (name, s) = background("OnePlus", "OnePlus");
        assert_eq!(name, "OnePlus");
        assert_eq!(s[0], ONEPLUS[0]);
        assert_eq!(s.len(), 4);
    }

    #[test]
    fn stock_android_needs_nothing_extra() {
        for (m, b) in [
            ("Google", "google"),
            ("motorola", "motorola"),
            ("Nothing", "Nothing"),
            ("unknown", "generic"),
            ("", ""),
        ] {
            assert_eq!(background(m, b), ("", &[][..]), "{m}");
        }
    }

    #[test]
    fn op() {
        let v = handle(
            "background",
            &json!({"manufacturer":"Xiaomi","brand":"Redmi"}),
        )
        .unwrap();
        assert_eq!(v["maker"], "Xiaomi");
        assert_eq!(v["screens"][0]["package"], "com.miui.securitycenter");
        let v = handle("background", &json!({})).unwrap();
        assert_eq!(v, json!({"maker":"","screens":[]}));
        assert!(handle("nope", &json!({})).is_none());
        let out = crate::call("device.background", r#"{"manufacturer":"vivo"}"#);
        assert!(out.contains("com.vivo.permissionmanager"), "{out}");
    }
}
