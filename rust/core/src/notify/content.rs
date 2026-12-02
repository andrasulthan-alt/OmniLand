//! Title and text as the shade shows them.

use crate::args;
use serde_json::Value;

/// Longest body the island keeps (characters).
pub const MAX_BODY: usize = 1000;

/// Separates title and body in a fingerprint.
const SEP: char = '\u{0}';

fn s(e: &Value, k: &str) -> String {
    args::str(e, k).trim().to_owned()
}

/// Title and body from a notification's extras: the latest chat message
/// (MessagingStyle, with the sender in group chats), the full BigText (Gmail),
/// inbox lines, the plain text, the summary or the ticker. Many apps (Google
/// Messages, Samsung Messages, Telegram) leave the plain text empty or put
/// "2 new messages" there.
///
/// Fields (all optional): `title`, `title_big`, `conversation_title`,
/// `is_group_conversation`, `messages:[{text, sender, sender_person}]` (oldest
/// first; only the last one is used), `big_text`, `text`, `text_lines:[...]`,
/// `summary_text`, `ticker`.
pub fn content(e: &Value) -> (String, String) {
    let conversation = s(e, "conversation_title");
    let mut title = s(e, "title");
    if title.is_empty() {
        title = s(e, "title_big");
    }
    if title.is_empty() {
        title = conversation.clone();
    }
    let mut body = String::new();

    if let Some(last) = e
        .get("messages")
        .and_then(Value::as_array)
        .and_then(|m| m.last())
    {
        let msg = s(last, "text");
        if !msg.is_empty() {
            let mut sender = s(last, "sender");
            if sender.is_empty() {
                sender = s(last, "sender_person");
            }
            // Some apps also set the conversation title in one-to-one chats, to the
            // other person's name: that is no group.
            let group = args::bool(e, "is_group_conversation")
                || (!conversation.is_empty() && conversation != sender);
            if group && !sender.is_empty() {
                // WhatsApp / Telegram groups: "Group" as title, "Sender: text" as body.
                if !conversation.is_empty() {
                    title = conversation.clone();
                }
                body = format!("{sender}: {msg}");
            } else {
                if title.is_empty() {
                    title = sender;
                }
                body = msg;
            }
        }
    }
    if body.is_empty() {
        body = s(e, "big_text");
    }
    if body.is_empty() {
        body = s(e, "text");
    }
    if body.is_empty() {
        body = args::strs(e, "text_lines")
            .iter()
            .map(|l| l.trim())
            .filter(|l| !l.is_empty())
            .collect::<Vec<_>>()
            .join("\n");
    }
    if body.is_empty() {
        body = s(e, "summary_text");
    }
    if body.is_empty() {
        body = s(e, "ticker");
    }
    if body.chars().count() > MAX_BODY {
        body = body.chars().take(MAX_BODY).collect();
    }
    (title.trim().to_owned(), body.trim().to_owned())
}

/// What "the same text" means for re-posts: title and body together.
pub fn fingerprint(title: &str, body: &str) -> String {
    format!("{title}{SEP}{body}")
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn c(e: Value) -> (String, String) {
        content(&e)
    }

    fn p(t: &str, b: &str) -> (String, String) {
        (t.to_owned(), b.to_owned())
    }

    #[test]
    fn plain() {
        assert_eq!(
            c(json!({"title":" Hi ","text":" there "})),
            p("Hi", "there")
        );
        assert_eq!(c(json!({"title_big":"Big","text":"x"})), p("Big", "x"));
        assert_eq!(c(json!({})), p("", ""));
    }

    #[test]
    fn whatsapp_group_message() {
        let e = json!({
            "title":"Family: Mum","text":"2 new messages","conversation_title":"Family",
            "is_group_conversation":true,
            "messages":[{"text":"old","sender":"Dad"},{"text":"Dinner at 7","sender":"Mum"}]
        });
        assert_eq!(c(e), p("Family", "Mum: Dinner at 7"));
    }

    #[test]
    fn one_to_one_with_conversation_title_is_no_group() {
        let e =
            json!({"conversation_title":"Alice","messages":[{"text":"See you","sender":"Alice"}]});
        assert_eq!(c(e), p("Alice", "See you"));
    }

    #[test]
    fn telegram_group_without_flag_uses_conversation_title() {
        let e = json!({"title":"Mum","conversation_title":"Family","messages":[{"text":"Hi","sender_person":"Mum"}]});
        assert_eq!(c(e), p("Family", "Mum: Hi"));
    }

    #[test]
    fn one_to_one_chat() {
        // Google Messages: no plain text, sender as title when the title is empty.
        let e = json!({"messages":[{"text":"See you","sender_person":"Alice"}],"text":""});
        assert_eq!(c(e), p("Alice", "See you"));
        let e = json!({"title":"Alice","text":"3 new messages","messages":[{"text":"Latest","sender":"Alice"}]});
        assert_eq!(c(e), p("Alice", "Latest"));
    }

    #[test]
    fn group_flag_without_sender() {
        let e = json!({"title":"T","is_group_conversation":true,"messages":[{"text":"msg"}]});
        assert_eq!(c(e), p("T", "msg"));
    }

    #[test]
    fn empty_last_message_falls_back() {
        let e = json!({"title":"T","text":"plain","messages":[{"text":"older","sender":"A"},{"text":"  "}]});
        assert_eq!(c(e), p("T", "plain"));
    }

    #[test]
    fn big_text_beats_text() {
        let e = json!({"title":"Gmail","text":"Short…","big_text":"The whole email"});
        assert_eq!(c(e), p("Gmail", "The whole email"));
    }

    #[test]
    fn inbox_lines_summary_ticker() {
        let e = json!({"title":"Inbox","text_lines":[" a ","", "  ", "b"]});
        assert_eq!(c(e), p("Inbox", "a\nb"));
        let e = json!({"title":"T","summary_text":"sum"});
        assert_eq!(c(e), p("T", "sum"));
        let e = json!({"ticker":" tick "});
        assert_eq!(c(e), p("", "tick"));
    }

    #[test]
    fn long_body_is_cut() {
        let e = json!({"text": "é".repeat(1500)});
        assert_eq!(c(e).1.chars().count(), MAX_BODY);
    }

    #[test]
    fn fingerprints() {
        assert_eq!(fingerprint("a", "b"), "a\u{0}b");
        assert_ne!(fingerprint("ab", ""), fingerprint("a", "b"));
    }
}
