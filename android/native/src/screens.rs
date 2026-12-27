use crate::image::{button_distance,button_signature,Frame,Rect,BUTTON_BYTES};

pub(crate) fn matches_marker(frame: &Frame, area: Rect, model: &[u8]) -> bool {
    button_signature(frame, area)
        .and_then(|colors| button_distance(model, &colors))
        .is_some_and(|error| error <= BUTTON_BYTES * 15)
}

// The village button alternates between a sword and a checked map.
// Keep the original full match, then check the yellow header and caption
// independently, with a bounded allowance for changes inside the icon.
pub(crate) fn matches_battle(model: &[u8], current: &[u8]) -> bool {
    let Some(error) = button_distance(model, current) else { return false };
    if error <= BUTTON_BYTES * 15 { return true; }
    if error > BUTTON_BYTES * 34 { return false; }
    const ROW: usize = 24 * 3;
    let yellow = |s: &[u8]| s[..ROW].chunks_exact(3)
        .filter(|p| p[0] > 210 && p[1] > 145 && p[2] < 105).count() >= 16;
    let close = |start: usize, end: usize| {
        model[start..end].iter().zip(&current[start..end])
            .map(|(a,b)| usize::from(a.abs_diff(*b))).sum::<usize>() <= (end-start)*9
    };
    yellow(model) && yellow(current) && close(0,ROW) && close(9*ROW,BUTTON_BYTES)
}

// Some tablet profiles include the border or just the icon. Check the
// persistent text band separately at the calibrated village HUD position.
pub(crate) fn village_caption(frame:&Frame, area:Rect) -> bool {
    let (w,h)=frame.size();
    if w<h || h<500 || area.x>w/6 || area.y<h*3/4 {return false}
    let rgb=|x:usize,y:usize| frame.rgb(x*h/650,y*h/650);
    let gold=|[r,g,b]:[u8;3]| r>205 && g>120 && g<240 && b<115;
    if ![21,104].iter().all(|&x| [555,579,605].iter().all(|&y|gold(rgb(x,y)))) {return false}
    // White lettering and dark outlines in both words, above a gold rim.
    [21,72].iter().all(|&x|{
        let mut white=0;
        let mut dark=0;
        for i in x..x+34 {
            for y in 616..633 {
                let [r,g,b]=rgb(i,y);
                if r>200 && g>200 && b>185 {white+=1}
                if r<105 && g<95 && b<90 {dark+=1}
            }
        }
        white>55 && dark>45
    })
}

#[test]
fn battle_icon_can_change_but_caption_must_match() {
    let original = [250, 200, 15].repeat(BUTTON_BYTES / 3);
    let mut updated = original.clone();
    updated[72..72*9].copy_from_slice(&[180,180,65].repeat(24*8));
    assert!(matches_battle(&original, &updated));
    updated[72*9..].fill(120);
    assert!(!matches_battle(&original, &updated));
}

pub(crate) fn find_return_area(frame: &Frame, area: Rect, model: &[u8]) -> Option<Rect> {
    if !frame.contains(area) {
        return None;
    }
    // The result panel can move vertically depending on the rewards shown.
    let tolerance = frame.size().1 / 8;
    let top = area.y.saturating_sub(tolerance);
    let bottom = (area.y + tolerance).min(frame.size().1.saturating_sub(area.h));
    (top..=bottom).step_by(3).chain(std::iter::once(area.y))
        .filter_map(|y| button_signature(frame, Rect { y, ..area })
            .and_then(|colors| button_distance(model, &colors)).map(|error| (error, y)))
        .min()
        .filter(|(error, _)| *error <= BUTTON_BYTES * 12)
        .map(|(_, y)| Rect { y, ..area })
}
