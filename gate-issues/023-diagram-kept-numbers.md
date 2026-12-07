# 023: SmartArt (diagram) parts keep numbers of up to six significant digits, and a few of up to eight digits

**Fixture and check:** L-01 on any pptx, docx or xlsx that holds a SmartArt diagram whose layout, style, data or drawing part has one of the values below. No committed fixture has a diagram (P05, P06 and P16 show `----` on the scoreboard).

**Observed.** After review M5-3-a (finding F1) the sanitizer keeps a number in a diagram part only when its range is what a real diagram holds. Ordinals, indices, counts, steps, priorities, revisions, resIds and the items of the list types (`dgm:cxn/@srcOrd`, `dgm:prSet/@presStyleIdx`, `dgm:cat/@pri`, `dgm:forEach/@st`, and so on) are kept only within 0..99999 or -99999..99999, and a list only up to 64 items. Everything outside is scrambled digit by digit. Five digits is below the six-digit run the gate tokenizes (CONTRACT 1.7), so those slots can no longer carry a checkable number. Three groups still can:

| Kept value | Slots | Longest kept | Why it is kept |
|---|---|---|---|
| Layout numbers of unbounded types (`KEEP_MEASURE short`) | `dgm:constr/@val,@fact`, `dgm:rule/@val,@fact,@max`, `dgm:shape/@rot`, `dgm:adj/@val`, `dgm:param/@val`, `dgm:prSet/@cust*` (percent or int), `dgm:sp3d/@z,@extrusionH,@contourW` | 6 significant digits | `xsd:double` and `xsd:int` have no bound. Layouts use small factors and font sizes, but scaling or rotation (`rot="5400000"` is 90 degrees) with 6 digits does appear. |
| Angles and sizes | `dgm:prSet/@custAng`, `dsp:txXfrm/@rot` (`a:ST_Angle`, 60000ths of a degree: 21600000 is a full turn) and `dgm:prSet/@custSzX,@custSzY` (EMU) | 8 digits | The type's real domain is up to 8 digits. |
| Shape id | `dsp:cNvPr/@id` (`a:ST_DrawingElementId`, `KEEP_REF index`) | 10 digits | Same posture as every `cNvPr/@id` (gate-issues/020). |

An author can choose some of these digits: a customised size or a constraint value of `19840512` is a valid value and a date of birth.

**Why the sanitizer does not scramble them.** Scrambling a layout constant changes how the diagram is laid out (a rotation, a scale, a text size); scrambling a size or an angle moves a shape. A layout definition is shared by every document that uses that layout, so its constants say little about one customer; a value in a user-customised `dgm:prSet` can.

**Question for the owner.** Which reading applies to kept diagram numbers?

1. **Kept values are structural.** The gate accepts digit runs in positions whose schema type is a layout number (as gate-issues/020 asks for typed structural values). The sanitizer then stays as it is.
2. **No digit run of six or more survives in a diagram part.** The sanitizer then narrows every slot above to five digits (`KEEP_MEASURE short` to 5 significant digits, angles to +-99999, sizes to +-99999) and scrambles `dsp:cNvPr/@id` from six digits. Layout, rotation and size of the SmartArt change slightly on output; the cached drawing part is a copy of what the layout produces, so an application that lays the diagram out again from the data and layout parts overwrites it.

**Related:** gate-issues/020 (typed structural digit runs), gate-issues/022.
