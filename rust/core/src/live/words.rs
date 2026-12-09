//! What a notification button does, read from its label in several languages
//! (word lists after Smart Island's VoipCallDetector, GPL-3.0).
//!
//! Labels are matched in lower case. Latin and Cyrillic words must stand alone
//! ("end" matches "End call" but not "Send"); Chinese and Japanese words match
//! anywhere, since those scripts don't put spaces between words.

/// A button's job, as far as the island cares.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Role {
    Answer,
    End,
    Speaker,
    Mute,
    Resume,
    Other,
}

impl Role {
    pub fn name(self) -> &'static str {
        match self {
            Role::Answer => "answer",
            Role::End => "end",
            Role::Speaker => "speaker",
            Role::Mute => "mute",
            Role::Resume => "resume",
            Role::Other => "other",
        }
    }
}

struct Words {
    whole: &'static [&'static str],
    anywhere: &'static [&'static str],
}

const ANSWER: Words = Words {
    whole: &[
        "answer",
        "accept",
        "pick up",
        "jawab",
        "terima",
        "angkat",
        "atender",
        "rispondi",
        "cevapla",
        "responder",
        "contestar",
        "annehmen",
        "d\u{e9}crocher",
        "\u{43e}\u{442}\u{432}\u{435}\u{442}\u{438}\u{442}\u{44c}", // ответить
    ],
    anywhere: &["\u{63a5}\u{542c}", "\u{5fdc}\u{7b54}"], // 接听 応答
};

const END: Words = Words {
    whole: &[
        "decline",
        "reject",
        "hang up",
        "hangup",
        "end",
        "leave",
        "disconnect",
        "tolak",
        "tutup",
        "akhiri",
        "akhiri panggilan",
        "tamatkan",
        "recusar",
        "desligar",
        "encerrar",
        "rifiuta",
        "termina",
        "reddet",
        "kapat",
        "colgar",
        "rechazar",
        "finalizar",
        "auflegen",
        "ablehnen",
        "raccrocher",
        "refuser",
        "\u{437}\u{430}\u{432}\u{435}\u{440}\u{448}\u{438}\u{442}\u{44c}", // завершить
        "\u{43e}\u{442}\u{43a}\u{43b}\u{43e}\u{43d}\u{438}\u{442}\u{44c}", // отклонить
    ],
    // 挂断 拒绝 切断 拒否
    anywhere: &[
        "\u{6302}\u{65ad}",
        "\u{62d2}\u{7edd}",
        "\u{5207}\u{65ad}",
        "\u{62d2}\u{5426}",
    ],
};

const SPEAKER: Words = Words {
    whole: &[
        "speaker",
        "loudspeaker",
        "speakerphone",
        "pengeras suara",
        "speaker ponsel",
        "speaker on",
        "altavoz",
        "lautsprecher",
        "haut-parleur",
        "alto-falante",
        "vivavoce",
        "\u{434}\u{438}\u{43d}\u{430}\u{43c}\u{438}\u{43a}", // динамик
    ],
    // 扬声器 免提 スピーカー
    anywhere: &[
        "\u{626c}\u{58f0}\u{5668}",
        "\u{514d}\u{63d0}",
        "\u{30b9}\u{30d4}\u{30fc}\u{30ab}\u{30fc}",
    ],
};

const MUTE: Words = Words {
    whole: &[
        "mute",
        "unmute",
        "bisukan",
        "bisu",
        "silenciar",
        "stumm",
        "stummschalten",
        "muet",
        "muto",
        "\u{432}\u{44b}\u{43a}\u{43b}. \u{437}\u{432}\u{443}\u{43a}", // выкл. звук
        "\u{431}\u{435}\u{437} \u{437}\u{432}\u{443}\u{43a}\u{430}",  // без звука
    ],
    anywhere: &["\u{9759}\u{97f3}", "\u{30df}\u{30e5}\u{30fc}\u{30c8}"], // 静音 ミュート
};

/// A paused timer or stopwatch offers to resume.
const RESUME: Words = Words {
    whole: &[
        "resume",
        "start",
        "continue",
        "lanjutkan",
        "mulai",
        "reanudar",
        "reprendre",
        "weiter",
        "riprendi",
        "continuar",
    ],
    anywhere: &[],
};

fn is_word_char(c: char) -> bool {
    c.is_alphanumeric() || c == '_'
}

/// True when `word` occurs in `text` with no letter or digit right before or after it.
fn has_whole(text: &str, word: &str) -> bool {
    let mut from = 0;
    while let Some(pos) = text[from..].find(word) {
        let start = from + pos;
        let end = start + word.len();
        let before_ok = !matches!(text[..start].chars().next_back(), Some(c) if is_word_char(c));
        let after_ok = !matches!(text[end..].chars().next(), Some(c) if is_word_char(c));
        if before_ok && after_ok {
            return true;
        }
        // Step one character forward (the word may start inside another occurrence).
        from = start + text[start..].chars().next().map_or(1, char::len_utf8);
    }
    false
}

fn matches(label: &str, words: &Words) -> bool {
    let l = label.to_lowercase();
    words.whole.iter().any(|w| has_whole(&l, w)) || words.anywhere.iter().any(|w| l.contains(w))
}

pub fn is_answer(label: &str) -> bool {
    matches(label, &ANSWER)
}

pub fn is_end(label: &str) -> bool {
    matches(label, &END)
}

pub fn is_resume(label: &str) -> bool {
    matches(label, &RESUME)
}

const PAUSE: Words = Words {
    whole: &[
        "pause",
        "jeda",
        "pausa",
        "pausar",
        "pausieren",
        "mettre en pause",
        "\u{43f}\u{430}\u{443}\u{437}\u{430}", // пауза
    ],
    anywhere: &["\u{6682}\u{505c}", "\u{4e00}\u{6642}\u{505c}\u{6b62}"], // 暂停 一時停止
};

/// Extra buttons a running timer or stopwatch has besides pause/resume.
const CLOCK_EXTRA: Words = Words {
    whole: &[
        "lap",
        "reset",
        "putaran",
        "atur ulang",
        "setel ulang",
        "reset ulang",
        "tambahkan 1 menit",
        "+1 menit",
        "+ 1 menit",
        "+1 mnt",
        "add 1 min",
        "add 1 minute",
        "add minute",
        "tambah 1 mnt",
        "tambah 1 menit",
        "+1 min",
        "+ 1 min",
    ],
    anywhere: &["+1:00", "+ 1:00", "+1m", "+ 1m"],
};

/// Buttons of an alarm (ringing or upcoming), which is not a timer.
const ALARM: Words = Words {
    whole: &[
        "snooze",
        "dismiss",
        "dismiss now",
        "tunda",
        "abaikan",
        "tutup alarm",
        "matikan alarm",
        "posponer",
        "schlummern",
        "rappel",
    ],
    anywhere: &[],
};

/// Pause, resume, "+1:00", lap or reset: a running or paused timer/stopwatch.
pub fn is_clock_control(label: &str) -> bool {
    matches(label, &PAUSE) || matches(label, &RESUME) || matches(label, &CLOCK_EXTRA)
}

pub fn is_alarm_control(label: &str) -> bool {
    matches(label, &ALARM)
}

/// Speaker and mute buttons of an ongoing call: useful, but never the main button.
pub fn is_call_toggle(label: &str) -> bool {
    matches(label, &SPEAKER) || matches(label, &MUTE)
}

/// The label's role; answer and end win over the others.
pub fn role(label: &str) -> Role {
    if is_answer(label) {
        Role::Answer
    } else if is_end(label) {
        Role::End
    } else if matches(label, &SPEAKER) {
        Role::Speaker
    } else if matches(label, &MUTE) {
        Role::Mute
    } else if is_resume(label) {
        Role::Resume
    } else {
        Role::Other
    }
}

/// Green-light buttons ("Answer") get the bright colour. Matched anywhere in the
/// label, as the button colour always was.
pub fn is_positive(label: &str) -> bool {
    let l = label.to_lowercase();
    ANSWER
        .whole
        .iter()
        .chain(ANSWER.anywhere)
        .any(|w| l.contains(w))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn answer_labels() {
        for l in [
            "Answer",
            "ACCEPT",
            "Pick up",
            "Jawab",
            "Terima",
            "Angkat",
            "Responder",
            "Contestar",
            "Annehmen",
            "Décrocher",
            "DÉCROCHER",
            "接听",
            "応答",
            "Ответить",
            "Answer video",
        ] {
            assert!(is_answer(l), "{l}");
            assert_eq!(role(l), Role::Answer, "{l}");
        }
        assert!(!is_answer("Answered call"));
        assert!(!is_answer("Unaccepted"));
    }

    #[test]
    fn end_labels() {
        for l in [
            "Decline",
            "Reject",
            "Hang up",
            "Hangup",
            "HANG UP",
            "End",
            "End call",
            "Leave",
            "Disconnect",
            "Tolak",
            "Tutup",
            "Akhiri",
            "Colgar",
            "Rechazar",
            "Finalizar",
            "Auflegen",
            "Ablehnen",
            "Raccrocher",
            "Refuser",
            "挂断",
            "拒绝",
            "切断",
            "拒否",
            "Завершить",
            "Отклонить",
        ] {
            assert!(is_end(l), "{l}");
            assert_eq!(role(l), Role::End, "{l}");
        }
        for l in ["Send", "Weekend", "Calendar", "Mute", "Speaker", "Reply"] {
            assert!(!is_end(l), "{l}");
        }
    }

    #[test]
    fn toggles_and_resume() {
        for l in [
            "Speaker",
            "Speaker on",
            "Lautsprecher",
            "Haut-parleur",
            "免提",
            "スピーカー",
        ] {
            assert_eq!(role(l), Role::Speaker, "{l}");
            assert!(is_call_toggle(l));
        }
        for l in ["Mute", "Unmute", "Bisukan", "Stumm", "静音"] {
            assert_eq!(role(l), Role::Mute, "{l}");
            assert!(is_call_toggle(l));
        }
        for l in [
            "Resume",
            "Start",
            "Continue",
            "Lanjutkan",
            "Mulai",
            "Weiter",
            "Riprendi",
        ] {
            assert!(is_resume(l), "{l}");
        }
        assert!(!is_resume("Pause"));
        assert!(!is_resume("Restart lap"));
        assert_eq!(role("Reply"), Role::Other);
        assert_eq!(role(""), Role::Other);
    }

    #[test]
    fn positive_is_a_substring_match() {
        assert!(is_positive("Answer"));
        assert!(is_positive("ANSWERED")); // as before: anywhere in the label
        assert!(is_positive("接听"));
        assert!(!is_positive("Decline"));
        assert!(!is_positive("Hang up"));
    }

    #[test]
    fn whole_word_edges() {
        assert!(has_whole("end", "end"));
        assert!(has_whole("x end.", "end"));
        assert!(!has_whole("ending", "end"));
        assert!(has_whole("sending end", "end"));
        assert!(!has_whole("éend", "end"));
        // Chinese characters are letters, so a Latin word right after one isn't alone.
        assert!(!has_whole("通话end", "end"));
    }
}
