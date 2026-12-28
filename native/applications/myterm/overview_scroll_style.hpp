#pragma once
#include <smallthingz/scroll_style.hpp>

// Applied only to the overview's real QScrollBar. The terminal's independent
// three-pixel scrollback indicator and its selection gestures are untouched.
using OverviewScrollStyle = smallthingz::ScopedWindowScrollStyle;
