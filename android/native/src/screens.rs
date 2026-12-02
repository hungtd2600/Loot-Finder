use crate::image::{button_distance,button_signature,Frame,Rect,BUTTON_BYTES};

pub(crate) fn matches_marker(frame: &Frame, area: Rect, model: &[u8]) -> bool {
    button_signature(frame, area)
        .and_then(|colors| button_distance(model, &colors))
        .is_some_and(|error| error <= BUTTON_BYTES * 15)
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
