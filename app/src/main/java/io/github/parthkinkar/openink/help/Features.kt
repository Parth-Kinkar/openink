package io.github.parthkinkar.openink.help

import io.github.parthkinkar.openink.settings.ToolId

/** The headings features are listed under when browsing. */
enum class Topic(val label: String) {
    WRITING("Pens and writing"),
    SELECT("Selecting and editing"),
    OBJECTS("Text, notes and pictures"),
    PAGES("Pages and paper"),
    PDF("PDFs and export"),
    VIEW("Moving around and reading"),
    SEARCH("Search, links and AI"),
    STUDY("Recording, tasks and focus"),
    LIBRARY("Library"),
    SAFE("Backup and app"),
}

/** A place in the notebook a feature can be shown at. */
enum class Spot {
    TEMPLATE, RESIZE_PAGE, SAVE_TEMPLATE, EXPORT, PAGES, SEARCH, SUMMARIZE, SWITCH, STYLUS_ONLY, NIGHT, VIEW_ONLY,
    SIDE_BY_SIDE, HIDE_NOTES, MARKS, TASKS, RELATED, RECORD, FOCUS, FOLD, CLEAR, SLIM_PAGES,
}

/** Where "show me" leads. */
sealed interface Place {
    /** A toolbar tool: picked, with its settings open. */
    data class InToolbar(val tool: ToolId) : Place
    /** A button or panel of an open notebook. */
    data class InNotebook(val spot: Spot) : Place
    /** A row in the full Settings, by its id in the settings search. */
    data class InSettings(val entry: String) : Place
    /** A page of the library (the name of a `LibraryPage`). */
    data class InLibrary(val page: String) : Place
}

/**
 * One thing Openink can do. [how] says where it is or how to do it. [words] are what people call it,
 * separated by commas: **a new feature gets an entry here, with everyday words.**
 */
data class Feature(val title: String, val topic: Topic, val how: String, val words: String, val place: Place? = null) {
    val id: String get() = title
}

object Features {
    private fun tool(t: ToolId) = Place.InToolbar(t)
    private fun at(s: Spot) = Place.InNotebook(s)
    private fun set(id: String) = Place.InSettings(id)
    private fun lib(page: String) = Place.InLibrary(page)

    val all: List<Feature> = listOf(
        // ---- Pens and writing
        Feature("Pens", Topic.WRITING, "Four pens: ballpoint, fountain, calligraphy and brush. Pick one in the pen's settings bar.", "ballpoint, fountain pen, calligraphy, brush, ink type, nib", tool(ToolId.PEN)),
        Feature("Tool settings", Topic.WRITING, "Tap a tool twice, quickly, to open its settings.", "double tap, tool options, settings card, gear", tool(ToolId.PEN)),
        Feature("Pen colour", Topic.WRITING, "Tap a colour in the pen's settings bar, or the colour wheel for any other.", "color, ink colour, colour picker, custom colour, colour wheel, hex", tool(ToolId.PEN)),
        Feature("Pick any colour", Topic.WRITING, "The colour wheel opens the picker: a grid, a spectrum or palettes, hex and RGB values, and the last colours you picked. The dropper takes a colour from the page. Shapes and tables also have an opacity.", "color picker, eyedropper, pipette, hex, rgb, spectrum, recent colours, opacity, transparent, transparency", tool(ToolId.PEN)),
        Feature("Edit the colour palette", Topic.WRITING, "The pencil beside the colours: remove, add or replace them.", "own colours, swatches, change colors, custom palette, add colour", tool(ToolId.PEN)),
        Feature("Pen thickness", Topic.WRITING, "Three widths in the settings bar. Tap the picked one again to set it with a slider.", "width, size, stroke, thin, thick, line weight, bigger pen", tool(ToolId.PEN)),
        Feature("Favourite pens", Topic.WRITING, "Save up to six pens with their colour and width in the pen's settings, and switch with a tap.", "favorite, preset, saved pens, quick pens, pen box", tool(ToolId.PEN)),
        Feature("Pressure sensitivity", Topic.WRITING, "Each pen has a pressure slider in its settings card. At 0 the line keeps one width.", "press harder, force, thickness changes, constant width, no pressure", tool(ToolId.PEN)),
        Feature("Dashed and dotted lines", Topic.WRITING, "In the ballpoint's settings, or under Style for writing you picked with the lasso.", "line style, dash, dots, pattern", tool(ToolId.PEN)),
        Feature("Steady lines", Topic.WRITING, "A slider in the pen's settings card evens out small shakes.", "stabilizer, stabiliser, smoothing, shaky hand, smooth handwriting, tremor", tool(ToolId.PEN)),
        Feature("Straight lines", Topic.WRITING, "Keep the pen still at the end of a line and it turns straight. It shows its angle and locks to every 45°. Tap it with a finger later to pull its ends. A rough circle, box, triangle, diamond, hexagon or arrow turns into a neat shape: keep the pen down to size it.", "hold to draw shapes, extend line, change line, longer line, hexagon, circle, rectangle, square, triangle, perfect shape, hold to straighten, angle, degrees, 45, straighten, perfect line, line tool, snap line", set("notebooks_hold_straight")),
        Feature("Highlighter", Topic.WRITING, "Always lies under your writing and a PDF's text.", "marker, highlight text, text marker, fluorescent", tool(ToolId.HIGHLIGHTER)),
        Feature("Straight highlighter", Topic.WRITING, "A switch in the highlighter's settings card makes every highlight a straight line.", "level highlight, highlight straight, even marker", tool(ToolId.HIGHLIGHTER)),
        Feature("Eraser", Topic.WRITING, "Erase parts or whole strokes, in the size you pick.", "rubber, erase, delete writing, stroke eraser, partial eraser, eraser size", tool(ToolId.ERASER)),
        Feature("Choose what the eraser removes", Topic.WRITING, "Tap a kind's icon in the eraser's bar to switch it on or off, or hold it for only that kind. Ink only leaves shapes, typed text and tape alone, and Highlighter only leaves everything but the highlighter. Tables, pictures and sticky notes stay until you switch them on.", "eraser filter, ink only, highlighter only, erase shape, erase text, erase table, erase picture, erase sticky note, protect", tool(ToolId.ERASER)),
        Feature("Eraser grows when moving fast", Topic.WRITING, "Rub fast for a bigger eraser.", "dynamic eraser, bigger eraser, eraser speed", set("notebooks_eraser_grows")),
        Feature("Back to the pen after erasing", Topic.WRITING, "The pen returns by itself when you lift the eraser.", "eraser switches back, auto switch, return to pen", set("notebooks_back_to_pen")),
        Feature("Scribble to erase", Topic.WRITING, "Scribble over writing with the pen to remove it.", "scratch out, gesture erase, cross out, zigzag", set("notebooks_scribble_erase")),
        Feature("Pen button", Topic.WRITING, "Hold it while you draw to erase, with an S Pen and many others. On a Moto, Honor or Huawei pen, double-press it to switch to the eraser and back.", "honor pencil, magic pencil, huawei, m-pencil, mpencil, moto pen, double tap, double click, s pen button, stylus button, side button, barrel button, eraser button"),
        Feature("Stylus only", Topic.WRITING, "Only the pen writes and fingers scroll. Fingers can draw again when it's off.", "palm rejection, finger drawing, draw with finger, hand touches, touch off, stop finger writing", at(Spot.STYLUS_ONLY)),
        Feature("Scroll with the pen", Topic.WRITING, "Drag the pen beside the page. Works with the pen, highlighter and sticky notes; on the page it writes as usual.", "pen scrolling, scroll page, gutter, margin, pan, move page with stylus"),
        Feature("Undo and redo", Topic.WRITING, "The two arrows at the start of the toolbar, or tap the page with two or three fingers.", "go back, mistake, revert, restore"),
        Feature("Finger taps", Topic.WRITING, "Tap the page with two fingers to undo and three to redo, or give the taps another job.", "gesture, two finger tap, three finger tap, shortcut", set("notebooks_finger_taps")),
        Feature("Hovering pen", Topic.WRITING, "Hold the pen just above the screen to see a dot, tool settings, notebooks and previews.", "hover, dot under the pen, cursor, pointer, air", set("appearance_hover_dot")),
        Feature("Shapes", Topic.WRITING, "Lines, arrows, polygons, solids, graphs and speech bubbles. All of them are in five groups in the shape tool's settings card, with a fill for the closed ones, with or without a border. Pin up to ten shapes to the bar and hold and drag to reorder. Tap the one in use to open the card; pinned or all shapes can keep their own look.", "circle, semicircle, half circle, double arrow, square, rectangle, arrow, ellipse, oval, draw shape, diagram, triangle, star, heart, hexagon, polygon, curve, cube, cylinder, cone, sphere, pyramid, prism, 3d, sine, cosine, parabola, axes, brace, speech bubble, geometry, filled shape, no border, borderless, without outline, pin shape, reorder shapes, remember look", tool(ToolId.SHAPE)),
        Feature("Change a shape later", Topic.WRITING, "Tap a placed shape with a finger, or with the shape tool. Pull its dots, or change its colours, fill, opacity, line type and thickness in the bar. The dashed square shows a frame to resize and turn it.", "edit shape, resize shape, handles, control points, axis length, amplitude, period, wavelength, sine wave, corner radius, rounded rectangle, dashed line, dotted, fill shape, line type, transparent, see-through, transparency", tool(ToolId.SHAPE)),
        Feature("Shapes line up", Topic.WRITING, "Dashed red lines show when a shape you draw, move or resize lines up with others, or is exactly as wide as high.", "snap, smart guides, alignment, align, square, circle, magnetic", tool(ToolId.SHAPE)),
        Feature("Ruler", Topic.WRITING, "A straight edge, protractor or set square the pen follows. One finger moves it, two turn it.", "protractor, set square, triangle, angle, measure, centimetres, inches, compass, geometry", tool(ToolId.RULER)),
        Feature("Laser pointer", Topic.WRITING, "A dot, a trail or lines that fade. Nothing is saved.", "presentation, present, teaching, pointer, fading ink, disappearing ink", tool(ToolId.LASER)),
        Feature("Tool order and hidden tools", Topic.WRITING, "Drag tools into your own order and hide those you don't use, in Settings or on the toolbar.", "customize toolbar, rearrange, remove tool, missing tool, reorder toolbar, hide button", set("notebooks_tools")),
        Feature("Arrange the bars", Topic.WRITING, "Hold a button to move it, drop it on ⋯ or Hide, or drag it back from ⋯. Reset is at the end.", "customize bar, rearrange buttons, move buttons, hide button, reset bar, add to bar, toolbar menu"),
        Feature("Toolbar position", Topic.WRITING, "At the top, bottom, left or right.", "move toolbar, left handed, side toolbar, bottom bar", set("notebooks_position")),

        // ---- Selecting and editing
        Feature("Lasso", Topic.SELECT, "Circle something to move, resize, rotate, copy or delete it.", "select, selection, move writing, resize, cut, grab, rectangle select", tool(ToolId.LASSO)),
        Feature("Choose what the lasso picks up", Topic.SELECT, "Tap a kind's icon in the lasso's bar to switch it on or off, or hold it for only that kind. Hold it again for everything.", "lasso filter, only handwriting, only highlighter, only text, only pictures, ignore", tool(ToolId.LASSO)),
        Feature("Select on touch", Topic.SELECT, "The hand in the lasso's bar: the lasso picks everything it touches, even a little.", "touch select, crossing, partly selected, select whole shape, select object", tool(ToolId.LASSO)),
        Feature("Change the colour or pen of writing", Topic.SELECT, "Circle it with the lasso, then use Colour, Thickness or Style in the bar.", "recolor, recolour, change ink color later, restyle", tool(ToolId.LASSO)),
        Feature("Rotate", Topic.SELECT, "Pick something with the lasso, then Turn → Rotate in the bar.", "turn, tilt, angle, spin", tool(ToolId.LASSO)),
        Feature("Flip", Topic.SELECT, "Pick something with the lasso, then Turn in the bar: flip horizontally or vertically. Typed text stays readable, and a table's columns or rows change places.", "mirror, mirror image, reflect, reverse, invert, upside down, symmetric, symmetry", tool(ToolId.LASSO)),
        Feature("Duplicate", Topic.SELECT, "Pick something with the lasso, then Duplicate in the bar.", "copy selection, clone, repeat", tool(ToolId.LASSO)),
        Feature("Copy and paste", Topic.SELECT, "Circle it with the lasso and tap Copy. Hold a finger on empty paper to paste there.", "paste image, long press, cut, copy between notebooks", tool(ToolId.LASSO)),
        Feature("Clipboard", Topic.SELECT, "The last 20 things you copied, in every notebook.", "clipboard history, copied, paste again, reuse", tool(ToolId.CLIPBOARD)),
        Feature("Tidy up handwriting", Topic.SELECT, "Circle writing with the lasso, then Writing → Tidy up. The slider sets how much.", "neat, straighten writing, align handwriting, beautify, messy, clean up", tool(ToolId.LASSO)),
        Feature("Handwriting to text", Topic.SELECT, "Circle writing with the lasso, then Writing → Convert to text.", "convert, ocr, recognize, recognise, typed text, digitize", tool(ToolId.LASSO)),
        Feature("Screenshot", Topic.SELECT, "Tap the screenshot button in the lasso's bar and draw around any part of the page, or pick something and tap More → Screenshot. Copy or share it, with the paper or on a transparent background.", "screenshot of a selection, share selection, picture of notes, snip, crop page, image copy, png, transparent background", tool(ToolId.LASSO)),
        Feature("Line things up", Topic.SELECT, "Pick several things, then More → Align. A single one lines up with its page. Order, beside it, brings things to the front or back.", "align left, center, centre, bring to front, send to back, layer order, z order, arrange", tool(ToolId.LASSO)),
        Feature("Keep aspect ratio", Topic.SELECT, "In More on the bar of what you picked. Switch it off to stretch things when you pull a corner.", "proportions, stretch, resize freely, lock ratio", tool(ToolId.LASSO)),
        Feature("Lock things in place", Topic.SELECT, "Pick something, then More → Lock. It can't be moved, resized or erased, and the lasso passes it by. With Lock on in the lasso's bar you can circle it and change it like anything else; More → Unlock frees it.", "protect, freeze, pin, prevent erase, unlock, fixed", tool(ToolId.LASSO)),
        Feature("Annotation layers", Topic.SELECT, "Open Layers from the notebook menu. Add a layer, choose where new writing goes, and hide, lock, rename or reorder layers. The eraser and lasso can work on this layer or all visible layers. Pick something, then More → Move to layer. Hidden layers are left out of visual exports but retained in editable backups.", "layers, annotation, overlay, separate notes, corrections, layer lock, layer visibility, move to layer, hide layer, layer eraser, layer lasso"),
        Feature("Insert space", Topic.SELECT, "Drag down to push everything below down, or up to close a gap.", "add room, make space, move everything down, gap, push down", tool(ToolId.SPACE)),
        Feature("Select words", Topic.SELECT, "Hold a finger on a word to select it, then drag the handles; near the top or bottom the page scrolls along. Copy, highlight, underline and more are on the bar.", "select text, copy text, long press word, text selection, pdf text"),
        Feature("Clear page", Topic.SELECT, "Removes ink and objects from every visible, unlocked layer on this page, regardless of eraser scope. Hidden and locked layers are kept. You can undo it.", "delete everything, erase all, empty page, clean page, clear canvas", at(Spot.CLEAR)),

        // ---- Text, notes and pictures
        Feature("Text box", Topic.OBJECTS, "Draw a box on the page and type. Tap a box with a finger to go on typing in it.", "type, typing, keyboard, font, bigger text, font size, bold, italic, underline, write text, narrower, wider, wrap, resize text box", tool(ToolId.TEXT)),
        Feature("Google Fonts", Topic.OBJECTS, "Settings → Fonts, or More fonts in the text tool's font menu: almost 2,000 free fonts, previewed with your own words before you download one.", "download font, more fonts, handwriting font, typeface, font preview, lettering, calligraphy font", set("fonts_google")),
        Feature("Your own fonts", Topic.OBJECTS, "Settings → Fonts, or More fonts in the text tool's font menu. Add a .ttf or .otf file. Works in tables too.", "import font, custom font, install font, typeface, ttf, otf, lettering", set("fonts_file")),
        Feature("Line, word and letter spacing", Topic.OBJECTS, "On the text tool's ⚙ card, while typing or for new text boxes.", "line height, leading, kerning, tracking, double spaced, space between lines, space between words, space between letters", tool(ToolId.TEXT)),
        Feature("Text on the paper's lines", Topic.OBJECTS, "Text tool, ⚙ card: Snap to lines. Typed text then stands on the ruled lines, grid or dots.", "snap to grid, snap to lines, align text, baseline, ruled paper, line up", tool(ToolId.TEXT)),
        Feature("Checkboxes in text", Topic.OBJECTS, "While typing in a text box, the checklist button adds boxes to tick.", "checklist, to do in note, tick box, bullet list", tool(ToolId.TEXT)),
        Feature("Stickers and elements", Topic.OBJECTS, "Its bar shows what you used, saved or copied lately: tap one to insert it, or drag it off the bar to where you want it. The button at the end, or two quick taps on the tool, opens the whole library. There, hold and drag one onto the page, or onto another one to rearrange. The star keeps it in Favourites, and its ⋮ renames, moves or deletes it.", "recent, recents, copied, library bar, rearrange stickers, reorder, delete sticker, favorite, sticker, library, elements, stamps, icons, svg, packs, callouts, badges, checkbox, labels", tool(ToolId.ELEMENTS)),
        Feature("Add to library", Topic.OBJECTS, "Circle something with the lasso, then More → Add to library. It stays there until you delete it.", "keep, reuse, own stickers, favourite drawing, save selection, element", tool(ToolId.LASSO)),
        Feature("Pictures", Topic.OBJECTS, "Insert from the gallery, up to 20 at once: together on the page or one per page. Or from the clipboard.", "image, photo, insert picture, gallery, camera, add image, several pictures, multiple images, many photos, one picture per page, slides", tool(ToolId.IMAGE)),
        Feature("Crop a picture", Topic.OBJECTS, "Hold a finger on the picture, then Crop in the bar.", "cut image, trim photo, resize picture"),
        Feature("Picture border, corners and opacity", Topic.OBJECTS, "Hold a finger on the picture and use the bar.", "transparent image, rounded corners, frame, fade picture"),
        Feature("Sticky notes", Topic.OBJECTS, "Tap to place one and type. With Stylus only on, a finger tap on a note edits it again, and a tap beside it finishes.", "post it, postit, memo, comment, annotation, note on page", tool(ToolId.STICKY)),
        Feature("Write on a sticky note", Topic.OBJECTS, "Write on an open note with the pen: the ink belongs to the note and moves, folds and resizes with it. Write and Type at its top switch between the two.", "handwriting on note, draw on sticky, pen in note, ink note, handwritten note", tool(ToolId.STICKY)),
        Feature("Fold sticky notes", Topic.OBJECTS, "The button in a note's corner folds it into a small marker. The ⋯ menu folds all.", "collapse notes, minimize, hide sticky, shrink", at(Spot.FOLD)),
        Feature("Move or delete a sticky note", Topic.OBJECTS, "Drag a folded note to move it, or hold it to select it. With the sticky note tool you can drag open notes too. Delete is on the bar of a selected note.", "drag note, remove sticky, delete memo, move marker, reposition"),
        Feature("Underline or strike through text", Topic.SELECT, "Hold a finger on a word, drag the handles, and tap Underline or Strikethrough. The line has your pen's colour.", "underline pdf, cross out, strikeout, strike out, line under words, mark text"),
        Feature("Handwriting that moves with its cell", Topic.OBJECTS, "What you write in a table's cell moves and resizes with the table. For older writing: lasso it, then Table → Attach to cell.", "write in table, attach, detach, ink in cells", tool(ToolId.TABLE)),
        Feature("Notes linked to a passage", Topic.OBJECTS, "Select text, or circle part of a page, and tap Add linked note.", "comment on text, annotate, linked note, margin note, footnote, remark"),
        Feature("Tables", Topic.OBJECTS, "Tap or drag to place one. Tap a cell to pick it, and again to type.", "grid, spreadsheet, rows, columns, cells", tool(ToolId.TABLE)),
        Feature("Pick and merge cells", Topic.OBJECTS, "Drag over cells to pick them, or tap the bars along the top and left for a column or row. The bar can merge, split, colour or delete them.", "join cells, combine, unmerge, split cell, cell border, select row, select column", tool(ToolId.TABLE)),
        Feature("More rows and columns", Topic.OBJECTS, "Drag the + at a table's corner to add or remove them, or tap it for one more.", "add row, add column, remove row, grow table, plus button", tool(ToolId.TABLE)),

        // ---- Pages and paper
        Feature("Paper colour", Topic.PAGES, "In the page template: white, black or any colour.", "black paper, dark paper, change paper, black background, page color, background colour, night paper, black page, yellow paper, cream", at(Spot.TEMPLATE)),
        Feature("Page templates", Topic.PAGES, "Ruled, grid, dotted, Cornell, planners, music and more.", "lined paper, lines, grid, squared, graph paper, dots, cornell, planner, calendar, music sheet, isometric, background, blank", at(Spot.TEMPLATE)),
        Feature("Line spacing", Topic.PAGES, "Sliders in the page template set the spacing and the width of the lines.", "wider lines, line height, density, grid size, narrow ruled, college ruled", at(Spot.TEMPLATE)),
        Feature("Page size", Topic.PAGES, "A3 to A7, B5, Letter, your screen's shape or your own size, in the page template.", "a4, a5, letter, landscape page, portrait page, custom size, full screen page, orientation", at(Spot.TEMPLATE)),
        Feature("Resize a page", Topic.PAGES, "Pull a page's edges to get more space around what you wrote.", "page margin, more space, enlarge page, extend page, bigger page, add margin, expand page, longer page, wider page, crop page", at(Spot.RESIZE_PAGE)),
        Feature("My templates", Topic.PAGES, "Make one from a page you wrote, a picture or a PDF page.", "own template, custom template, import template, save page as template, reuse page", at(Spot.SAVE_TEMPLATE)),
        Feature("Add a page", Topic.PAGES, "Pull up at the end of the last page, or tap Pages, then Add page.", "new page, insert page, more pages, next page, blank page", at(Spot.SLIM_PAGES)),
        Feature("Move, copy or delete pages", Topic.PAGES, "In the page manager: hold a page to drag it, or use its ⋮ menu.", "reorder pages, rearrange, duplicate page, delete page, sort pages, page organizer, thumbnails", at(Spot.PAGES)),
        Feature("Pages bar", Topic.PAGES, "Tap Pages for page pictures beside the paper. Tap one to go there, hold it to see it larger, ⋮ to insert, copy or delete.", "compact pages, page thumbnails, sidebar, page strip, page pictures, left panel, quick page navigation, preview, peek, larger, enlarge, add page", at(Spot.SLIM_PAGES)),
        Feature("Fast scrolling", Topic.PAGES, "Scroll a little and a handle shows at the edge. Drag it to fly through a long notebook or PDF.", "scrollbar, scroll bar, scroll handle, thumb, long pdf, jump to page, scroll faster", set("notebooks_fast_scroll")),
        Feature("Bookmarks", Topic.PAGES, "Tap the ribbon beside the page number at the bottom; it shows when you scroll. Or use the page manager.", "mark page, favourite page, ribbon, save page, remember page", at(Spot.PAGES)),
        Feature("Infinite canvas", Topic.PAGES, "A notebook without pages that grows as you write: New, then Infinite canvas.", "whiteboard, endless page, unlimited, mind map, board, no pages", lib("HOME")),

        // ---- PDFs and export
        Feature("Import a PDF", Topic.PDF, "In the library: New, then Import PDF. Or share a PDF to Openink from another app.", "open pdf, annotate pdf, textbook, slides, powerpoint, word, ebook, add pdf, several pdfs, merge pdf", lib("HOME")),
        Feature("Import a PDF into your notes", Topic.PDF, "In the page organizer: Import PDF. Or in a page's ⋮ menu: Import PDF after. Take all pages or some, and choose where they go.", "insert pdf, add pdf to notebook, existing notebook, middle of notes, pdf between pages, add slides, worksheet, append pdf, combine, merge", at(Spot.PAGES)),
        Feature("Import a folder", Topic.PDF, "In the library: New, then Import folder. Its subfolders come along.", "many pdfs, bulk import, whole folder, move from another app", lib("HOME")),
        Feature("Export as PDF", Topic.PDF, "The whole notebook, this page or chosen pages. A PDF with side notes can take them along, beside its pages or after them.", "share notes, save as pdf, print, export with notes, append notes, send notebook, download, export page, single page, page range", at(Spot.EXPORT)),
        Feature("Export as pictures", Topic.PDF, "PNG pictures, also with a transparent background.", "png, image export, jpg, save as image, transparent", at(Spot.EXPORT)),
        Feature("Edit a PDF in its original file", Topic.PDF, "Switch it on in Settings, then open a PDF and choose Edit this file. Your writing is saved into it when you leave.", "write into pdf, save back to pdf, original file, same file, without importing, without exporting, annotate in place, overwrite pdf, source file", set("original_pdfs")),
        Feature("PDF outline", Topic.PDF, "The PDF's own chapters, in the page manager.", "table of contents, chapters, toc, sections, contents", at(Spot.PAGES)),
        Feature("Open links with one tap", Topic.SEARCH, "On: tap anything you linked to go there. Off: a tap on the badge shows the link first.", "hyperlink tap, disable link tap, accidental link", set("notebooks_tap_links")),
        Feature("Links in PDFs", Topic.PDF, "A quick tap on a link opens it, or jumps to its place in the PDF.", "hyperlink, url, table of contents link, clickable", set("notebooks_pdf_links")),
        Feature("PDF and notes side by side", Topic.PDF, "Notes beside a PDF, or any two notebooks.", "split screen, two notes, split view, multi window, dual, notes next to pdf", at(Spot.SIDE_BY_SIDE)),
        Feature("Send to notes", Topic.PDF, "With notes beside a PDF: select its text or circle a part, then Send to notes.", "copy from pdf, extract, quote, clip pdf, excerpt", at(Spot.SIDE_BY_SIDE)),
        Feature("Hide my notes", Topic.PDF, "Shows the plain PDF without your writing.", "original pdf, clean pdf, hide ink, hide annotations, without notes", at(Spot.HIDE_NOTES)),

        // ---- Moving around and reading
        Feature("Zoom", Topic.VIEW, "Pinch with two fingers. Tap the number in the page and zoom chip for presets.", "magnify, enlarge, fit page, fit width, zoom in, percent"),
        Feature("Double tap to zoom", Topic.VIEW, "Tap the page twice with a finger: the whole page, then the page as wide as the screen. Works with Stylus only on, and in view-only.", "fit page, fit content, fit width, whole page, double-tap, quick zoom", set("notebooks_double_tap")),
        Feature("Lock the zoom", Topic.VIEW, "Tap the zoom number after scrolling, then Lock zoom.", "zoom changes, stop zooming, fixed zoom, accidental zoom"),
        Feature("Go to a page", Topic.VIEW, "Tap the page number after scrolling, or open the page manager.", "jump to page, page number, find page", at(Spot.PAGES)),
        Feature("Back and forward", Topic.VIEW, "After a jump to another page, a small pill at the bottom left leads back, and then forward again.", "history, previous page, last position, where was i, return, go back to page, undo jump, answers at the back"),
        Feature("Night mode", Topic.VIEW, "Shows paper, writing and PDFs dark. Your saved colours don't change.", "dark mode pdf, invert colors, dark page, reading at night, eyes, dark notes", at(Spot.NIGHT)),
        Feature("Pure black night mode", Topic.VIEW, "Black pages and background in place of dark grey.", "amoled, oled, true black, black night, black background in night mode", set("appearance_night_black")),
        Feature("Darken pictures in night mode", Topic.VIEW, "Pictures are shown dark too.", "invert images, bright pictures at night", set("appearance_darken_pics")),
        Feature("View only", Topic.VIEW, "Locks the notebook, so nothing changes while you read.", "read only, reading mode, lock notebook, no editing, hide toolbar, prevent changes", at(Spot.VIEW_ONLY)),
        Feature("Tabs", Topic.VIEW, "Every open notebook gets a tab at the top. Hold one for more.", "multiple notebooks, open several, switch notes, tab bar", set("notebooks_tabs")),
        Feature("Switch notebook", Topic.VIEW, "Recent notebooks and the rest of the folder, without going back to the library.", "other notebook, change note, recent notes, quick switch", at(Spot.SWITCH)),
        Feature("Keep the screen awake", Topic.VIEW, "The screen stays on while a notebook is open.", "screen turns off, timeout, dims, sleep, always on", set("appearance_awake")),

        // ---- Search, links and AI
        Feature("Search in a notebook", Topic.SEARCH, "Finds typed text, PDF text and your handwriting.", "find word, find in note, look up, ctrl f", at(Spot.SEARCH)),
        Feature("Handwriting search", Topic.SEARCH, "Reads your handwriting on this tablet, so you can search it.", "find handwriting, recognition, ocr, index", set("hw_toggle")),
        Feature("Handwriting language", Topic.SEARCH, "The language your handwriting is read in.", "german, french, spanish, chinese, japanese, hindi, recognition language", set("hw_lang")),
        Feature("Highlights & notes list", Topic.SEARCH, "Every highlight, underlined passage, sticky note and bookmark in one list you can share.", "list of highlights, summary of highlights, all annotations, collect highlights, all comments", at(Spot.MARKS)),
        Feature("Link to a page, notebook or website", Topic.SEARCH, "Circle something with the lasso, then Links → Link. Tap it to go there, or hold it to change or remove the link.", "link to another note, web address, url, email, backlink, internal link, connect notes, wiki link, obsidian, hyperlink note", tool(ToolId.LASSO)),
        Feature("Related notes", Topic.SEARCH, "Links and shared words between this notebook and others.", "similar notes, backlinks, connections", at(Spot.RELATED)),
        Feature("Graph", Topic.SEARCH, "A map of your notebooks and what connects them. Tap one for its details, then follow its links, tags and key terms from there.", "mind map, network, knowledge graph, connections, obsidian", lib("GRAPH")),
        Feature("Summarize", Topic.SEARCH, "An AI summary of a page, a range or the whole notebook. Works on the tablet.", "summary, summarise, ai, key points, study notes, questions, quiz", at(Spot.SUMMARIZE)),
        Feature("Explain with AI", Topic.SEARCH, "Hold a finger on a word, select the text and tap the sparkle.", "explain, ask ai, what does this mean, simple words, chatgpt"),
        Feature("AI models", Topic.SEARCH, "Free models that run on this tablet, as optional downloads.", "download model, offline ai, gemma, qwen, local llm", set("ai_summary_model")),
        Feature("Claude and Gemini API keys", Topic.SEARCH, "Use your own key for better summaries.", "cloud ai, api key, anthropic, google ai, chatgpt", set("ai_cloud")),

        // ---- Recording, tasks and focus
        Feature("Tape", Topic.STUDY, "Drag a strip over an answer. Tap to uncover or cover it, even in View only. Hover the pen to peek. Erase the strip to remove it. Exports and reopened notes show it covered.", "revision, hide answers, study, flashcards, mask, recall", tool(ToolId.TAPE)),
        Feature("Audio recording", Topic.STUDY, "Record while you write, then tap a word, or a line or shape you held the pen still for, to hear that moment.", "record lecture, microphone, voice, sound, audio notes, mic, playback", at(Spot.RECORD)),
        Feature("Place a recording on the page", Topic.STUDY, "In the recording card: the three dots of a recording, then Place on page, then tap the spot. A tap on it plays, holding it shows Rename and Remove from page.", "audio icon in note, insert recording, attach sound, voice note, audio on page, pin recording", at(Spot.RECORD)),
        Feature("Rename a recording", Topic.STUDY, "You're asked for a name after Stop. Later: tap the name in the player, or hold the recording on the page.", "recording name, title, label audio", at(Spot.RECORD)),
        Feature("Pause a recording", Topic.STUDY, "Pause in the recording card or the notification, and go on in the same recording.", "pause recording, resume, break, stop for a moment", at(Spot.RECORD)),
        Feature("Bookmarks in a recording", Topic.STUDY, "While recording, tap the bookmark beside the red time; while playing, the one in the player. Its list jumps to them.", "mark a moment, timestamp, important moment, exam hint, flag, chapter", at(Spot.RECORD)),
        Feature("Skip silence", Topic.STUDY, "The double arrow in the player jumps over quiet parts of a recording. The sound itself isn't changed.", "silent parts, quiet, faster playback, remove pauses, trim silence", at(Spot.RECORD)),
        Feature("To-do list", Topic.STUDY, "Tasks with due dates, reminders, repeats and lists.", "tasks, todo, reminder, checklist, due date, planner, homework", lib("TASKS")),
        Feature("Tasks of this notebook", Topic.STUDY, "A panel with this notebook's to-dos.", "todo panel, notebook tasks", at(Spot.TASKS)),
        Feature("Make a task from handwriting", Topic.STUDY, "Circle writing with the lasso, then Writing → Make task.", "handwritten todo, tick handwriting, reminder from note", tool(ToolId.LASSO)),
        Feature("Todoist sync", Topic.STUDY, "Your tasks also in Todoist.", "todoist, sync tasks, external to-do", set("todo_sync")),
        Feature("Focus timer", Topic.STUDY, "Focus sessions with breaks.", "pomodoro, study timer, countdown, stopwatch, clock, concentration", at(Spot.FOCUS)),
        Feature("Focus sounds", Topic.STUDY, "Rain, noise, waves and more, in the focus timer's card.", "white noise, rain, music, brown noise, binaural, ambient, lofi, background sound", at(Spot.FOCUS)),
        Feature("Focus stats", Topic.STUDY, "Your focus time in rings and charts, with a colour for each notebook, your best hours, a daily goal and a streak. Tap Stats beside Focus on Home, or on the focus timer.", "study time, statistics, history, calendar, streak, daily goal, hours studied, chart, graph, ring, best time of day, journal", set("focus_stats")),
        Feature("Focus and break lengths", Topic.STUDY, "How long sessions and breaks last.", "timer length, 50 minutes, session length", set("focus_length")),

        // ---- Library
        Feature("Folders", Topic.LIBRARY, "New, then Folder. Folders can hold folders and have a colour.", "subfolder, nested, organize, organise, directory, folder colour", lib("FOLDERS")),
        Feature("Tags", Topic.LIBRARY, "⋯ on a notebook or folder, then Tags.", "label, category, group, colour label", lib("NOTEBOOKS")),
        Feature("Favourites", Topic.LIBRARY, "Star a notebook in its ⋮ menu.", "favorite, star, pin, pinned notebook", lib("FAVOURITES")),
        Feature("Sort notebooks", Topic.LIBRARY, "The sort button in the library's top bar, or hold a card and drag it for your own order.", "order, alphabetical, by date, arrange, custom order, a to z", lib("NOTEBOOKS")),
        Feature("Grid or list view", Topic.LIBRARY, "The two buttons in the library's top bar.", "layout, list, tiles, thumbnails, view", lib("NOTEBOOKS")),
        Feature("Move or delete several notebooks", Topic.LIBRARY, "Select in the library's top bar, then tap the ones you want.", "multi select, bulk, batch, delete many, move many, export many", lib("NOTEBOOKS")),
        Feature("Lock a notebook", Topic.LIBRARY, "The ⋮ menu on its card in the library, then Lock. It opens with your fingerprint or the tablet's screen lock.", "password, pin, fingerprint, private, hide notes, protect, secret, secure, face unlock, biometric", lib("NOTEBOOKS")),
        Feature("Rename a notebook", Topic.LIBRARY, "The ⋮ menu on its card in the library.", "change title, name, retitle", lib("NOTEBOOKS")),

        // ---- Backup and app
        Feature("Google Drive backup", Topic.SAFE, "Backs up your notes to your own Drive, with PDF copies. Off until you connect it.", "sync, cloud, backup, back up, other device, second tablet, google account, restore", set("drive_sync")),
        Feature("Save your settings", Topic.SAFE, "Keeps your settings, pens and toolbar in your own Drive, by device, or in a file. Use them on a new or second device.", "backup settings, restore settings, preferences, copy settings, same toolbar, favourite pens, palettes, new tablet, reinstall, phone, export settings, import settings", set("settings_sets")),
        Feature("Notes folder", Topic.SAFE, "Saves every notebook to a folder you pick, without an account. Deleted notebooks stay there for 30 days.", "backup, local backup, sd card, syncthing, nas, export all, restore, recover deleted notebook, recycle bin, trash, files, new tablet, dropbox, onedrive, nextcloud", set("notes_folder")),
        Feature("Keep notes when uninstalling", Topic.SAFE, "Tick Keep app data in Android's uninstall dialog, and your notes are back when you install Openink again on this tablet.", "uninstall, reinstall, remove app, delete app, lose notes, keep data"),
        Feature("Dark theme", Topic.SAFE, "The app's own look: light, dark or like the tablet.", "dark mode, light mode, theme, appearance, night theme", set("appearance_theme")),
        Feature("Pure black theme", Topic.SAFE, "Black in place of dark grey in the dark theme.", "amoled, oled, true black, black app, black theme", set("appearance_pure_black")),
        Feature("Storage used", Topic.SAFE, "What takes up space, and Clear cache.", "disk space, clear cache, size, full storage, memory", set("storage_cache")),
        Feature("What leaves this tablet", Topic.SAFE, "Every service Openink can talk to, and whether it's on.", "privacy, data, tracking, offline, internet, security", set("privacy_services")),
        Feature("Updates", Topic.SAFE, "Check for a new version and install it.", "update app, new version, latest, upgrade, download apk", set("about_update")),
        Feature("What's new", Topic.SAFE, "What changed in each version.", "changelog, new features, release notes, history", set("about_news")),
        Feature("Report a bug", Topic.SAFE, "A short form or GitHub, both in your browser.", "problem, crash, error, broken, not working, contact, help, support, feedback", set("about_news_feedback")),
    )

    fun byId(id: String): Feature? = all.firstOrNull { it.id == id }
}
