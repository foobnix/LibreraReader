/*
 * The bridge between Librera and foliate-js.
 *
 * Librera calls window.libreraCall(id, method, argsJson) from FoliateRenderer and gets the answer
 * back through the injected `librera` interface - librera.reply(id, json) or librera.fail(id, msg).
 * Everything here runs in the WebView; nothing blocks, because the Java side is what waits.
 *
 * Geometry: every rectangle handed back is normalized to the page, 0..1 with the origin at the top
 * left, which is the shape Librera's TextWord and PageLink already use. It is worked out from the
 * section's own iframe: the paginator keeps the section in an iframe inside a scrolled container,
 * so that iframe's bounding rect in this document already has the scroll offset and the page
 * padding folded into it, and a rect inside the section only has to be shifted by it.
 */

import './foliate/view.js'

// foliate is written for a current browser, and a WebView can be years old: Android 12 ships 91.
// It calls these only once a book opens, so they are in time here, after its modules are loaded.
if (!Object.groupBy) {
    Object.groupBy = (items, key) => {
        const groups = Object.create(null)
        let i = 0
        for (const item of items) (groups[key(item, i++)] ??= []).push(item)
        return groups
    }
}
if (!Map.groupBy) {
    Map.groupBy = (items, key) => {
        const groups = new Map()
        let i = 0
        for (const item of items) {
            const group = key(item, i++)
            if (!groups.has(group)) groups.set(group, [])
            groups.get(group).push(item)
        }
        return groups
    }
}
if (!Array.prototype.at) {
    Array.prototype.at = function (index) {
        return this[index < 0 ? this.length + index : index]
    }
}
if (!Array.prototype.findLastIndex) {
    Array.prototype.findLastIndex = function (test) {
        for (let i = this.length - 1; i >= 0; i--) if (test(this[i], i, this)) return i
        return -1
    }
}

let view = null
let config = null
/** The visible Range of the page the book is on, from the paginator's own relocate event. */
let visible = null
/**
 * Bumped on every relocate, so a navigation can wait for the one that belongs to it rather than
 * reading a range left over from the page before.
 */
let relocateCount = 0
/** Resolvers waiting on the next relocate; a timed-out one is harmless, its promise is settled. */
const relocateWaiters = []
/** How long to wait for a relocate before giving up on it, as long as painted()'s own backstop. */
const RELOCATE_TIMEOUT_MS = 400
/** How long a section's embedded fonts may take to load before it is measured without them. */
const FONTS_TIMEOUT_MS = 3000
/** How long the images on a page may take to decode before it is drawn without them. */
const IMAGES_TIMEOUT_MS = 3000
/** How long the page may take to come out at a size it was given before it is used as it is. */
const RESIZE_TIMEOUT_MS = 3000

const reply = (id, value) => window.librera.reply(id, JSON.stringify(value))
const fail = (id, error) => window.librera.fail(id, String((error && error.stack) || error))
const log = message => {
    try {
        window.librera.log(String(message))
    } catch (e) {
        // the interface is gone; nothing to do about it here
    }
}

window.addEventListener('error', event => {
    log('UNCAUGHT ' + (event.message || '') + ' at ' + (event.filename || '') + ':' + (event.lineno || 0)
        + ' ' + ((event.error && event.error.stack) || ''))
})
window.addEventListener('unhandledrejection', event => {
    log('UNHANDLED REJECTION ' + ((event.reason && event.reason.stack) || event.reason))
})

window.libreraCall = (id, method, argsJson) => {
    (async () => {
        try {
            const handler = handlers[method]
            if (!handler) throw new Error('no such method: ' + method)
            reply(id, (await handler(argsJson ? JSON.parse(argsJson) : {})) || {})
        } catch (e) {
            fail(id, e)
        }
    })()
}

/**
 * Resolves once the browser has laid out and painted, so a capture gets the page that was asked
 * for.
 *
 * Two frames is the reliable signal, but this WebView is never attached to a window, and Chromium
 * throttles - sometimes stops - requestAnimationFrame for a view it believes nobody can see. A
 * timer is therefore raced against the frames: whichever arrives first wins, so a throttled view
 * still makes progress instead of hanging every call until it times out.
 */
const painted = () => {
    // Reading a layout property forces the layout to be up to date there and then, which is the
    // part a capture actually depends on - a page drawn half way through being laid out is a
    // blank page. Both documents are asked, because the text is in the section's iframe.
    try {
        void document.documentElement.offsetHeight
        const current = contents()
        if (current && current.doc && current.doc.documentElement) {
            void current.doc.documentElement.offsetHeight
        }
    } catch (e) {
        // measuring is best effort; the wait below still happens
    }
    return new Promise(resolve => {
        let settled = false
        const finish = () => {
            if (settled) return
            settled = true
            resolve()
        }
        requestAnimationFrame(() => requestAnimationFrame(finish))
        // The WebView is parked out of sight, and a view nobody can see has its frames throttled
        // - sometimes stopped. So a timer backs the frames up rather than the call hanging. It is
        // long enough to cover a section that was slow to lay out, which 64ms was not.
        setTimeout(finish, 400)
    })
}

/**
 * Resolves once a relocate has happened since the counter read `since`.
 *
 * The paginator fires relocate asynchronously, after the frames painted() waits on, so without
 * this a navigation can return while `visible` is still the range of the page before it. Usually
 * the event has already arrived by the time this is called and it resolves at once; the timer is
 * only for a navigation that moves nothing and so never relocates at all.
 */
const relocated = since => {
    if (relocateCount !== since) return Promise.resolve()
    return new Promise(resolve => {
        let settled = false
        const finish = () => {
            if (settled) return
            settled = true
            resolve()
        }
        relocateWaiters.push(finish)
        setTimeout(finish, RELOCATE_TIMEOUT_MS)
    })
}

/**
 * Resolves once the section on screen is laid out for good, so its page count and the page an
 * anchor is on can be read - without waiting for anything to be drawn.
 *
 * The paginator measures a section synchronously while loading it, so both are already known
 * when its goTo resolves: the iframe's load event it waits for comes after the section's
 * stylesheets and images, and its expand() forces the layout to measure it. The one thing that
 * still moves the text afterwards is a web font the book embeds, which arrives after the layout
 * that asked for it; the paginator lays the section out again when the fonts are ready, and this
 * waits for that. Frames - what painted() waits for - change nothing here, and waiting for two of
 * them per section was half the time a walk of the book took.
 */
const laidOut = () => {
    const current = contents()
    const fonts = current && current.doc ? current.doc.fonts : null
    if (!fonts || fonts.status !== 'loading') return Promise.resolve()
    // The paginator's own handler was registered on the same promise first, so it has relaid
    // the section out by the time this resolves. The timer is for a font that never arrives.
    return Promise.race([fonts.ready, new Promise(resolve => setTimeout(resolve, FONTS_TIMEOUT_MS))])
}

/**
 * Loads every font the section declares that is not in yet; true when one had to be.
 *
 * Waiting on `fonts.ready` is not enough: it only covers the faces already loading, and a face
 * starts loading when text needs it, which can be after the check. A section is a new document
 * every time it is loaded - and TTS reading ahead loads one on nearly every page - so its fonts
 * load again each time. Headings and text are in different files (Literata Bold and Regular), and
 * a page drawn while one of them was still loading came out with the heading and no text, or with
 * nothing at all; the reader kept that bitmap.
 */
const loadFonts = async () => {
    const current = contents()
    const fonts = current && current.doc ? current.doc.fonts : null
    if (!fonts) return false
    const pending = []
    fonts.forEach(face => {
        if (face.status === 'unloaded' || face.status === 'loading') {
            pending.push(face.load().catch(() => null))
        }
    })
    if (!pending.length) return false
    await Promise.race([Promise.all(pending), new Promise(resolve => setTimeout(resolve, FONTS_TIMEOUT_MS))])
    return true
}

/** The section document currently loaded, or null. */
const contents = () => {
    const all = view && view.renderer ? view.renderer.getContents() : null
    return all && all.length ? all[0] : null
}

/**
 * Decodes the images on the page the book is on, and says how many there are.
 *
 * A picture reaches the view's frames some frames after the page is laid out, and this view,
 * parked out of sight, is drawn without waiting for them: a full-page cover - a large JPEG -
 * came out as a plain sheet of the background. The count is what tells Librera such a page is
 * worth drawing again, as the text count does for a page of words; the decode, done before the
 * next draw, makes the picture ready for it. Only the images on the page are asked for when the
 * paginator has said which page that is: decode() on one already decoded costs nothing.
 */
const decodeImages = async () => {
    const current = contents()
    const doc = current && current.doc
    if (!doc || !doc.images || !doc.images.length) return 0
    // The page landed on, when the paginator has said which that is: right after a move it may
    // not have yet, and the range is still the previous section's - then the whole section's
    const page = visible && visible.startContainer && visible.startContainer.ownerDocument === doc
        && typeof visible.intersectsNode === 'function' ? visible : null
    const pending = []
    for (const img of doc.images) {
        if (!img.getAttribute('src') || typeof img.decode !== 'function') continue
        if (page) {
            try {
                if (!page.intersectsNode(img)) continue
            } catch (e) {
                // not comparable: decode it anyway
            }
        }
        // and drawn in the frame that has them: the compositor otherwise leaves a large picture
        // out of the frame and paints it in a later one ("checker-imaging"), and a view parked
        // out of sight gets no later frame before it is captured
        if (img.decoding !== 'sync') img.decoding = 'sync'
        pending.push(img.decode().catch(() => null))
    }
    if (!pending.length) return 0
    await Promise.race([Promise.all(pending), new Promise(resolve => setTimeout(resolve, IMAGES_TIMEOUT_MS))])
    return pending.length
}

/** The size of this page in CSS pixels: the whole shell, which is what gets captured. */
const pageSize = () => ({
    width: document.documentElement.clientWidth,
    height: document.documentElement.clientHeight,
})

/**
 * Resolves once the page is the size the WebView was given, in its device pixels; false when it
 * never came to be.
 *
 * The WebView's new size reaches this page some time after its layout params are set, and frames
 * go by meanwhile. A book whose pages were counted then was counted at the size before, and that
 * count was kept in the index cache: with a page half as wide, half of its pages were never shown.
 */
const resized = async (width, height) => {
    const dpr = window.devicePixelRatio || 1
    // A page is a whole number of CSS pixels, so it can be short of the size by part of one
    const done = () => {
        const size = pageSize()
        return Math.abs(size.width - width / dpr) < 1.5 && Math.abs(size.height - height / dpr) < 1.5
    }
    const until = performance.now() + RESIZE_TIMEOUT_MS
    while (!done()) {
        if (performance.now() > until) return false
        await new Promise(resolve => setTimeout(resolve, 10))
    }
    return true
}

/**
 * Where a section's iframe sits in this document. A rect from inside the section is shifted by
 * this to land in the captured page.
 */
const frameOffset = doc => {
    const frame = doc && doc.defaultView ? doc.defaultView.frameElement : null
    if (!frame) return null
    const rect = frame.getBoundingClientRect()
    return { left: rect.left, top: rect.top }
}

const rectWidth = rect => rect.right - rect.left
const rectHeight = rect => rect.bottom - rect.top

/** A section rect as a fraction of the page, or null when it is not on this page. */
const normalize = (rect, offset, size) => {
    if (!rect) return null
    // Measured from the edges, not read off the rectangle: the boxes of a word broken across
    // lines are built here out of several of the browser's, and those carry edges only.
    if (!rectWidth(rect) && !rectHeight(rect)) return null
    const left = (offset.left + rect.left) / size.width
    const right = (offset.left + rect.right) / size.width
    const top = (offset.top + rect.top) / size.height
    const bottom = (offset.top + rect.bottom) / size.height
    // Anything off this page belongs to a neighbouring column. A sliver of slack either side
    // keeps a glyph that straddles the edge rather than dropping it.
    if (right <= 0.001 || left >= 0.999) return null
    return {
        l: Math.max(0, Math.min(1, left)),
        t: Math.max(0, Math.min(1, top)),
        r: Math.max(0, Math.min(1, right)),
        b: Math.max(0, Math.min(1, bottom)),
    }
}

/**
 * Whether a word's box on one line is this page's, which is more than touching it. The columns lie
 * as far apart as the paginator's container is long, and that is shorter than the page by the
 * margins outside it: the end of every line of the page before can reach into that margin. It is
 * clipped there, so it is not seen, but taken for this page's those words are spoken at its top,
 * and a narrow one - "и" - starts a selection it is not in. A word goes with the page whose
 * container its middle is in; the container stands in the middle of the page.
 */
const onPage = (rect, offset, size) => {
    const vertical = view.renderer.sideProp === 'height'
    const page = vertical ? size.height : size.width
    const shown = view.renderer.size || page
    const middle = vertical ? offset.top + (rect.top + rect.bottom) / 2
        : offset.left + (rect.left + rect.right) / 2
    return Math.abs(middle - page / 2) < shown / 2
}

/** The text nodes a range covers, each with the part of it that is covered. */
const textIn = range => {
    const root = range.commonAncestorContainer
    const parts = []
    const add = node => {
        const from = node === range.startContainer ? range.startOffset : 0
        const to = node === range.endContainer ? range.endOffset : node.nodeValue.length
        if (to > from) parts.push({ node, from, to })
    }
    if (root.nodeType === Node.TEXT_NODE) {
        add(root)
        return parts
    }
    const walker = root.ownerDocument.createTreeWalker(root, NodeFilter.SHOW_TEXT)
    // From where the range starts, not from the top: an FB2 is one section of a whole book
    const start = range.startContainer
    walker.currentNode = start
    let node = start.nodeType === Node.TEXT_NODE ? start : walker.nextNode()
    for (; node; node = walker.nextNode()) {
        if (range.intersectsNode(node)) add(node)
        else if (parts.length) break
    }
    return parts
}

/** Elements a whitespace node beside can never be drawn: the line starts or ends at them. */
const BREAKING = new Set(['P', 'DIV', 'BR', 'HR', 'LI', 'UL', 'OL', 'DL', 'DT', 'DD', 'TABLE', 'TR',
    'TD', 'TH', 'TBODY', 'THEAD', 'TFOOT', 'BLOCKQUOTE', 'SECTION', 'ARTICLE', 'ASIDE', 'HEADER',
    'FOOTER', 'NAV', 'FIGURE', 'FIGCAPTION', 'PRE', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6', 'HEAD',
    'BODY'])

const upper = node => node && node.nodeType === Node.ELEMENT_NODE ? node.nodeName.toUpperCase() : ''

/**
 * Whether a text node of nothing but whitespace is drawn as a space between two words.
 *
 * `<span>red</span> <em>fox</em>` has its one space in a text node of its own, and without it the
 * page reads "redfox" - spoken as one word, found by search as one word (issue 1716). Most such
 * nodes in a book are the source's newlines and indentation between paragraphs, which render
 * nowhere: the tags either side say so for nearly all of them without asking the layout, and the
 * rest are kept only if the browser gives them a box.
 */
const drawnSpace = (node, range) => {
    if (BREAKING.has(upper(node.previousSibling)) || BREAKING.has(upper(node.nextSibling))) return false
    if (!node.previousSibling && !node.nextSibling && BREAKING.has(upper(node.parentNode))) return false
    try {
        range.selectNodeContents(node)
        return range.getClientRects().length > 0
    } catch (e) {
        return false
    }
}

/**
 * The text nodes worth looking at: those the visible range covers, else the whole section. With
 * `breaks`, the <br> elements among them too, in document order.
 */
const textNodes = (doc, breaks = false) => {
    const root = visible && visible.commonAncestorContainer
        && doc.contains(visible.commonAncestorContainer)
        ? (visible.commonAncestorContainer.nodeType === Node.TEXT_NODE
            ? visible.commonAncestorContainer.parentNode
            : visible.commonAncestorContainer)
        : doc.body
    if (!root) return []
    const probe = doc.createRange()
    const show = NodeFilter.SHOW_TEXT | (breaks ? NodeFilter.SHOW_ELEMENT : 0)
    const walker = doc.createTreeWalker(root, show, {
        acceptNode(node) {
            if (node.nodeType === Node.ELEMENT_NODE) {
                // Skip, not reject: the text inside the element is still wanted
                return upper(node) === 'BR' ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_SKIP
            }
            if (!node.nodeValue) return NodeFilter.FILTER_REJECT
            const name = upper(node.parentNode)
            // Neither of these is on the page even though it is in the document
            if (name === 'SCRIPT' || name === 'STYLE' || name === 'HEAD') return NodeFilter.FILTER_REJECT
            if (!node.nodeValue.trim() && !drawnSpace(node, probe)) return NodeFilter.FILTER_REJECT
            return NodeFilter.FILTER_ACCEPT
        },
    })
    const nodes = []
    let node
    while ((node = walker.nextNode())) nodes.push(node)
    probe.detach && probe.detach()
    return nodes
}

/** The nearest block ancestor, so the page's text can be grouped into paragraphs. */
const blockOf = node => {
    let el = node.parentNode
    while (el && el.nodeType === Node.ELEMENT_NODE) {
        const display = el.ownerDocument.defaultView.getComputedStyle(el).display
        if (display && display !== 'inline' && display !== 'inline-block') return el
        el = el.parentNode
    }
    return node.parentNode
}

/**
 * Text as the rest of Librera should see it.
 *
 * The conversion puts a soft hyphen inside every long word so the engine can break it (see
 * HypenUtils), and a browser keeps those characters in the DOM whether or not it drew one. They
 * are invisible, so they must not reach a selection the reader copies, the text TTS speaks, or the
 * bookmark anchor - MuPDF's text layer does not carry them either, and the two engines have to
 * agree for a reading position to survive a switch between them.
 */
const readable = text => text.replace(/\u00AD/g, '')

const escapeHtml = text => text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')

/**
 * Every word of the page with its rectangle, in reading order, spaces included as words of their
 * own - the shape MuPdfPage builds for Librera, so selection, search and TTS cannot tell them
 * apart. Each word is measured with a Range rather than by wrapping it in an element, so the
 * book's own layout is not disturbed by being measured.
 */
const collectWords = () => {
    const current = contents()
    if (!current) return { words: [] }
    const doc = current.doc
    const offset = frameOffset(doc)
    if (!offset) return { words: [] }
    const size = pageSize()
    const words = []
    const range = doc.createRange()
    const gap = doc.createRange()
    // The word added last, with where it came from, for the next one to be joined to
    let last = null

    /**
     * Whether a run that starts a text node carries on the word the previous text node ended
     * with - "cata<em>logue</em>", where the markup splits one word into two text nodes. MuPDF
     * joins those into one word, and search, which matches word by word, finds only whole words:
     * as two words "catalogue" was not found at all (issue 1718). Nothing may lie between the two
     * nodes, and the two pieces must sit side by side on one line: text nodes of two paragraphs,
     * or either side of a <br> or a picture, touch in the DOM as well but not on the page.
     */
    const continues = (node, from, rect) => {
        if (!last || last.space || last.node === node || from !== 0) return false
        if (last.to !== last.node.nodeValue.length) return false
        const prev = last.rect
        if (rect.top >= prev.bottom || rect.bottom <= prev.top) return false
        const slack = Math.max(2, 0.2 * Math.min(rectHeight(rect), rectHeight(prev)))
        if (Math.min(Math.abs(rect.left - prev.right), Math.abs(prev.left - rect.right)) > slack) {
            return false
        }
        gap.setStart(last.node, last.to)
        gap.setEnd(node, 0)
        return gap.toString() === ''
    }

    /** Adds one word for a range of a text node that is known to sit on a single line. */
    const add = (node, from, to, text, rect) => {
        const space = /^\s*$/.test(text)
        // The whitespace a line wraps on sits at the end of that line, and the browser gives it
        // the whole rest of the line's width. Highlighted, that draws a band down the right
        // margin beside every line of a selection. A space is never much wider than it is tall,
        // whatever the justification stretches it to, so that is what decides.
        if (space && rectWidth(rect) > 3 * rectHeight(rect)) return
        if (!onPage(rect, offset, size)) return
        const box = normalize(rect, offset, size)
        if (!box) return
        box.w = readable(text)
        if (!space && continues(node, from, rect)) {
            const word = last.box
            word.w += box.w
            word.l = Math.min(word.l, box.l)
            word.t = Math.min(word.t, box.t)
            word.r = Math.max(word.r, box.r)
            word.b = Math.max(word.b, box.b)
            last = { node, to, rect, box: word, space }
            return
        }
        words.push(box)
        last = { node, to, rect, box, space }
    }

    /**
     * A run of the text node as one or more words - one per line it is laid out on.
     *
     * A range that crosses a line break has a bounding box that is the union of both lines: as
     * wide as the column and as tall as two lines, which draws a selection as a block over the
     * text rather than a highlight on it. It happens constantly in a real book - the whitespace
     * between two words is usually a newline and the next line's indentation in the source, and
     * that run is exactly what a line wraps on, while a long word carries a soft hyphen it can be
     * broken at.
     *
     * So the boxes are the ones the browser reports for the run, each of which is by definition a
     * single line, and every character is handed to the box that contains it. Taking the boxes as
     * given, rather than looking for the character the line changes at, is what makes this hold
     * for a word broken at a soft hyphen - where the hyphen is drawn on the line before the break
     * and the characters either side of it are not where counting would put them.
     */
    const addRun = (node, from, to, isSpace) => {
        range.setStart(node, from)
        range.setEnd(node, to)
        const rects = Array.from(range.getClientRects())
        const text = node.nodeValue

        if (rects.length <= 1) {
            add(node, from, to, isSpace ? ' ' : text.slice(from, to),
                rects.length ? rects[0] : range.getBoundingClientRect())
            return
        }
        if (isSpace) {
            // Whitespace collapses to a single space wherever it is drawn; the rest of the run
            // renders nowhere, so the first box is the whole of it.
            add(node, from, to, ' ', rects[0])
            return
        }

        // The boxes grouped into lines. A word broken at a soft hyphen has three boxes on two
        // lines - the text before the break, the hyphen the browser drew for it, and the rest -
        // and the first two belong to one line and one highlight.
        const lines = []
        for (const rect of rects) {
            const last = lines[lines.length - 1]
            if (last && Math.abs(last.top - rect.top) <= 1) {
                last.left = Math.min(last.left, rect.left)
                last.right = Math.max(last.right, rect.right)
                last.bottom = Math.max(last.bottom, rect.bottom)
            } else {
                lines.push({ left: rect.left, top: rect.top, right: rect.right, bottom: rect.bottom })
            }
        }
        if (lines.length <= 1) {
            add(node, from, to, text.slice(from, to), range.getBoundingClientRect())
            return
        }

        // Where each line's text ends, found by growing the range from the start of the run: the
        // box of a range only reaches a line once the range does. Measuring whole ranges rather
        // than single characters is what makes this hold - a character can have no box of its own
        // at all, which is how the soft hyphen at a break behaves.
        let start = from
        for (let k = 0; k < lines.length; k++) {
            let end = start
            if (k === lines.length - 1) {
                end = to
            } else {
                const limit = lines[k].bottom + 1
                while (end < to) {
                    range.setStart(node, from)
                    range.setEnd(node, end + 1)
                    if (range.getBoundingClientRect().bottom > limit) break
                    end++
                }
            }
            if (end > start) {
                add(node, start, end, text.slice(start, end), lines[k])
            }
            start = end
        }
    }

    for (const node of textNodes(doc)) {
        const text = node.nodeValue
        let i = 0
        while (i < text.length) {
            // A run of whitespace is one word, a run of non-whitespace is one word
            const isSpace = /\s/.test(text[i])
            let end = i + 1
            while (end < text.length && /\s/.test(text[end]) === isSpace) end++
            try {
                addRun(node, i, end, isSpace)
            } catch (e) {
                // a node that moved under us; the rest of the page is still worth having
            }
            i = end
        }
    }
    range.detach && range.detach()
    gap.detach && gap.detach()
    return { words }
}

/**
 * The page as the pseudo-HTML Librera's TTS and its text export read: a <p> per paragraph with
 * the lines joined, and a <pause> around a paragraph set larger than the body text. This is what
 * MuPDF's own fz_print_stext_page_as_html_my writes, so TxtUtils.replaceHTMLforTTS and
 * replacePDFEndLine need no special case for this engine.
 */
const collectText = () => {
    const current = contents()
    if (!current) return { html: '', text: '' }
    const doc = current.doc
    const offset = frameOffset(doc)
    if (!offset) return { html: '', text: '' }
    const size = pageSize()
    const bodyFont = config ? config.fontSizePx / cssScale() : 0

    // The paragraphs of this page, in order, each with the text that is actually on it
    const blocks = []
    const seen = new Map()
    const range = doc.createRange()
    for (const node of textNodes(doc, true)) {
        if (node.nodeType === Node.ELEMENT_NODE) {
            // A <br> ends a line - a line of verse, say - with no space in the text either side:
            // "one<br/>two" would be read "onetwo". Only a paragraph already on this page gets it.
            const entry = seen.get(blockOf(node))
            if (entry) entry.text += ' '
            continue
        }
        try {
            range.selectNodeContents(node)
        } catch (e) {
            continue
        }
        if (!normalize(range.getBoundingClientRect(), offset, size)) {
            // The whole node is off this page; its words cannot be on it either
            continue
        }
        const block = blockOf(node)
        let entry = seen.get(block)
        if (!entry) {
            entry = { text: '', size: 0 }
            seen.set(block, entry)
            blocks.push(entry)
            try {
                const style = doc.defaultView.getComputedStyle(block)
                entry.size = parseFloat(style.fontSize) || 0
            } catch (e) {
                entry.size = 0
            }
        }
        // Only the part of the node that is on this page
        const text = node.nodeValue
        let i = 0
        let piece = ''
        while (i < text.length) {
            const isSpace = /\s/.test(text[i])
            let end = i + 1
            while (end < text.length && /\s/.test(text[end]) === isSpace) end++
            try {
                range.setStart(node, i)
                range.setEnd(node, end)
                // A word hyphenated across two pages has a box on each, and goes with the first:
                // on both it would be read twice, once either side of the page turn. A word that
                // opens a column can also have an empty box left at the end of the column before.
                const rects = Array.from(range.getClientRects())
                const first = rects.find(r => r.width > 0) || rects[0]
                if (first && normalize(first, offset, size) && onPage(first, offset, size)) {
                    piece += isSpace ? ' ' : text.slice(i, end)
                }
            } catch (e) {
                // skip this run
            }
            i = end
        }
        entry.text += piece
    }
    range.detach && range.detach()

    let html = ''
    let plain = ''
    for (const block of blocks) {
        const text = readable(block.text).replace(/\s+/g, ' ').trim()
        if (!text) continue
        // By a margin: the size read back is rounded, and at some font and screen sizes it comes out
        // a hair above the body's own, which would put a pause around every paragraph of the book,
        // one of them in the middle of a sentence that goes on over the page
        const heading = bodyFont > 0 && block.size > bodyFont * 1.05
        if (heading) html += '<pause>'
        html += '<p>' + escapeHtml(text) + ' </p>\n'
        if (heading) html += '<pause>\n'
        plain += text + ' '
    }
    return { html, text: plain.trim() }
}

/**
 * Takes the book to a resolved target and says where in its section that turned out to be, as
 * the fraction Librera's page index turns into a page.
 *
 * Where it actually landed, rather than where it was aimed: an anchor inside a section resolves
 * to an element or a Range, and only the paginator knows which of its pages that fell on.
 */
const landOn = async target => {
    await view.renderer.goTo(target)
    await laidOut()
    const renderer = view.renderer
    const textPages = Math.max(1, (renderer.pages || 3) - 2)
    return textPages <= 1 ? 0
        : Math.min(1, Math.max(0, (renderer.page - 1) / (textPages - 1)))
}

/** The first rectangle with an area at or after a node, or null; an empty anchor has none. */
const firstRect = (doc, node) => {
    const area = rects => Array.from(rects || []).find(r => r.width > 0 && r.height > 0)
    if (node && typeof node.getClientRects === 'function') {
        const own = area(node.getClientRects())
        if (own) return own
    }
    // `<a id="..."></a>` - the kind MOBI and FB2 conversions put before a heading - takes up no
    // room, so the text after it stands in for it
    const start = node && node.nodeType ? node : node?.startContainer
    if (!start) return null
    const walker = doc.createTreeWalker(doc.body || doc.documentElement,
        NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT)
    walker.currentNode = start
    for (let i = 0, next = walker.nextNode(); next && i < 500; i++, next = walker.nextNode()) {
        if (next.nodeType === Node.TEXT_NODE) {
            if (!next.nodeValue.trim()) continue
            const range = doc.createRange()
            range.selectNodeContents(next)
            const rect = area(range.getClientRects())
            if (rect) return rect
        } else if (next.localName === 'img' || next.localName === 'svg') {
            const rect = area(next.getClientRects())
            if (rect) return rect
        }
    }
    return null
}

/**
 * Where an anchor in the section on screen sits, as the fraction Librera's page index turns into
 * a page - measured on the layout already there, so nothing moves.
 *
 * It is the page the paginator itself would scroll to for that anchor (see its scrollToAnchor):
 * the column the anchor's first rectangle falls in. Null when the anchor cannot be measured.
 */
const fractionOfAnchor = (doc, anchor) => {
    const renderer = view.renderer
    const size = renderer.size
    const textPages = Math.max(1, (renderer.pages || 3) - 2)
    if (!size || textPages <= 1) return textPages <= 1 ? 0 : null
    const rect = firstRect(doc, anchor)
    if (!rect) return null
    const vertical = (doc.defaultView?.getComputedStyle(doc.documentElement)?.writingMode || '')
        .startsWith('vertical')
    const rtl = !vertical && view.book?.dir === 'rtl'
    const offset = rtl ? renderer.pages * size - rect.right
        : vertical ? rect.top : rect.left
    const page = Math.abs(Math.floor(offset / size) + (rtl ? -1 : 1))
    return Math.min(1, Math.max(0, (page - 1) / (textPages - 1)))
}

/**
 * The contents as toc() answers them, resolved by the last index walk, with the page size they
 * were resolved at. Null before a walk, and stale once the page size changes; the styles are set
 * once, at open, so the size is all a layout can change by.
 */
let walkedToc = null

const layoutKey = () => {
    const size = pageSize()
    return size.width + 'x' + size.height
}

/**
 * The table of contents in order, each entry resolved to its section, and the entries whose
 * place inside it depends on the layout - those with a #fragment - for the caller to land on.
 */
const contentsEntries = () => {
    const toc = []
    const inside = []
    const walk = (items, level) => {
        if (!items || level > 16) return
        for (const item of items) {
            if (item.label) {
                const entry = { title: String(item.label).trim(), level, href: item.href || '' }
                try {
                    const target = item.href ? view.resolveNavigation(item.href) : null
                    if (target && typeof target.index === 'number') {
                        entry.index = target.index
                        entry.fraction = typeof target.anchor === 'number' ? target.anchor : 0
                        if (typeof target.anchor === 'function') inside.push({ entry, target })
                    }
                } catch (e) {
                    // an entry whose target is broken still belongs in the contents
                }
                toc.push(entry)
            }
            walk(item.subitems, level + 1)
        }
    }
    walk(view.book.toc, 0)
    return { toc, inside }
}

/** The links on this page: a target section and fraction for an internal one, a url otherwise. */
const collectLinks = async () => {
    const current = contents()
    if (!current) return { links: [] }
    const doc = current.doc
    const offset = frameOffset(doc)
    if (!offset) return { links: [] }
    const size = pageSize()
    const links = []
    const book = view.book
    const section = book.sections[current.index]
    for (const anchor of doc.querySelectorAll('a[href]')) {
        const rect = normalize(anchor.getBoundingClientRect(), offset, size)
        if (!rect) continue
        const raw = anchor.getAttribute('href')
        if (!raw) continue
        // A href in a section is relative to that section, so it has to be made book-absolute
        // before the book can resolve it - the same two steps foliate's own click handler takes.
        const href = (section && section.resolveHref) ? section.resolveHref(raw) : raw
        const external = book.isExternal ? book.isExternal(href) : /^(https?|mailto|tel):/i.test(href)
        if (external) {
            links.push(Object.assign(rect, { url: raw }))
            continue
        }
        try {
            const target = view.resolveNavigation(href)
            if (target && typeof target.index === 'number') {
                let fraction = typeof target.anchor === 'number' ? target.anchor : 0
                // A #fragment in this same section - every link of a MOBI or an FB2, whose whole
                // book is one section - is measured where it lies, or it would open the section's
                // first page. One in another section keeps that section's start.
                if (typeof target.anchor === 'function' && target.index === current.index) {
                    const measured = fractionOfAnchor(doc, target.anchor(doc))
                    if (measured != null) fraction = measured
                }
                links.push(Object.assign(rect, { index: target.index, fraction }))
            }
        } catch (e) {
            // a href this book resolves to nothing; leave it out rather than guess
        }
    }
    return { links }
}

/**
 * Device pixels to the CSS pixel for the sizes Librera works out - the font size and the margins.
 * They are in the system's default display's pixels, which are not this WebView's own where it is
 * on another display (Samsung DeX: the phone's screen and the monitor), so they are divided by the
 * density they were worked out in, and the WebView scales the CSS pixels to its own display.
 */
const cssScale = (cfg = config) => (cfg && cfg.fontDensity) || window.devicePixelRatio || 1

/** SVG attributes that some books write in lowercase, with their real spelling. */
const SVG_ATTRIBUTES = [['viewbox', 'viewBox'], ['preserveaspectratio', 'preserveAspectRatio']]

/**
 * Gives a section's SVG back the attributes a book spelled in lowercase. fb2mobi covers write
 * `<svg width="100%" height="100%" viewbox="0 0 573 800">`: an HTML parser fixes the case, so
 * MuPDF and a browser show the picture fitted, but foliate reads the section as XML, where
 * `viewbox` is not `viewBox`. The SVG then has no viewBox, the image is drawn at its own size and
 * clipped to the SVG's box - a corner of the cover on an empty page.
 */
const fixSvgAttributes = doc => {
    if (!doc || !doc.getElementsByTagNameNS) return
    for (const svg of doc.getElementsByTagNameNS('http://www.w3.org/2000/svg', '*')) {
        for (const [lower, name] of SVG_ATTRIBUTES) {
            const value = svg.getAttribute(lower)
            if (value === null) continue
            if (!svg.hasAttribute(name)) svg.setAttribute(name, value)
            svg.removeAttribute(lower)
        }
    }
}

/**
 * Reads the book's own `text-align:justify` as the alignment chosen in the reader. That one is a
 * rule on body, div, p and span, and most books justify their paragraphs by a class or a style
 * attribute, which outweighs it. Only the justify is replaced, where it is written: an !important
 * rule would flatten the titles and verses a book centres too. As fz_css_justify_as in MuPDF.
 *
 * Called before applyStyles, which writes the reader's own stylesheets anew: a user's custom CSS
 * keeps what it says.
 */
const replaceJustify = (doc, align) => {
    if (!doc || !align) return
    const replace = style => {
        if (style && style.textAlign === 'justify')
            style.setProperty('text-align', align, style.getPropertyPriority('text-align'))
    }
    const walk = sheet => {
        let rules
        try {
            rules = sheet.cssRules
        } catch (e) {
            return // a stylesheet from elsewhere, which may not be read
        }
        for (const rule of rules || []) {
            replace(rule.style)
            if (rule.styleSheet) walk(rule.styleSheet) // @import
            else if (rule.cssRules) walk(rule) // @media, @supports
        }
    }
    for (const sheet of doc.styleSheets) walk(sheet)
    for (const el of doc.querySelectorAll('[style*="justify" i]')) replace(el.style)
    // The old attribute, on elements the reader's rule does not name: <td align="justify">
    for (const el of doc.querySelectorAll('[align="justify" i]')) el.setAttribute('align', align)
}

/** The styles, with the root font size the engine was configured with. */
const applyStyles = () => {
    if (!view || !view.renderer || !config) return
    const dpr = cssScale()
    // The page is captured at device pixels while CSS lays out in CSS pixels, so the size MuPDF
    // would have been laid out with has to be divided by the ratio between them.
    // !important, as the root size is the reader's: calibre books put a class on <html>
    // (`.calibre{font-size:1em}`), and with the same specificity and coming later it would reset
    // the root to the WebView's 16px default, so the font size setting did nothing.
    const root = ':root{font-size:' + (config.fontSizePx / dpr) + 'px !important;}'
    view.renderer.setStyles([root + (config.before || ''), config.after || ''])
}

/**
 * An epub is a zip, and zip.js unpacks it with the browser's DecompressionStream, which knows
 * 'deflate-raw' only from Chromium 103. A WebView older than that - Android 12 as it ships has 91 -
 * cannot read a single book, so there it is given a stream that does the same with fflate.
 *
 * fflate here has only the zlib call, which skips a two byte header and drops the four byte
 * checksum at the end without reading it: raw deflate between those two is all it takes.
 */
const provideInflate = async () => {
    try {
        new DecompressionStream('deflate-raw')
        return
    } catch (e) {
        // an older WebView, or one with no such stream at all
    }
    const [{ configure }, { unzlibSync }] = await Promise.all([
        import('./foliate/vendor/zip.js'),
        import('./foliate/vendor/fflate.js'),
    ])
    class RawInflate extends TransformStream {
        constructor() {
            const chunks = []
            super({
                transform(chunk) {
                    chunks.push(chunk)
                },
                flush(controller) {
                    const size = chunks.reduce((sum, chunk) => sum + chunk.length, 0)
                    const zlib = new Uint8Array(size + 6)
                    zlib.set([0x78, 0x01])
                    let offset = 2
                    for (const chunk of chunks) {
                        zlib.set(chunk, offset)
                        offset += chunk.length
                    }
                    controller.enqueue(unzlibSync(zlib))
                },
            })
        }
    }
    configure({ DecompressionStream: RawInflate })
}

const handlers = {
    /** Creates the view, opens the book, and sets the page up as one paginated column. */
    async open(cfg) {
        await provideInflate()
        config = cfg
        walkedToc = null
        document.documentElement.style.background = cfg.background
        document.body.style.background = cfg.background

        view = document.createElement('foliate-view')
        document.body.append(view)
        view.addEventListener('relocate', event => {
            // The detail is foliate's own lastLocation: the visible range and the CFI for it,
            // which it computes on every relocate whether or not anyone asks.
            visible = event.detail ? event.detail.range : null
            relocateCount++
            for (const waiter of relocateWaiters.splice(0, relocateWaiters.length)) waiter()
        })
        view.addEventListener('load', event => {
            // Before the paginator lays the section out and sizes its images
            fixSvgAttributes(event.detail && event.detail.doc)
            replaceJustify(event.detail && event.detail.doc, config.justifyAs)
            // Each section gets the styles as it loads; the paginator re-applies them itself on a
            // section change, but the root font size is ours to keep setting.
            applyStyles()
        })

        const started = performance.now()
        const response = await fetch(cfg.book)
        if (!response.ok) throw new Error('could not read the book: ' + response.status)
        const blob = await response.blob()
        const fetched = performance.now()
        // The name decides the format foliate picks; it is an epub by the time it reaches here
        await view.open(new File([blob], 'book.epub', { type: 'application/epub+zip' }))
        const parsed = performance.now()

        const renderer = view.renderer
        const dpr = window.devicePixelRatio || 1
        renderer.setAttribute('flow', 'paginated')
        // Every one of the paginator's own defaults is replaced here. Left alone they would add a
        // second set of margins on top of the reader's: a 720px cap on the text column, a 48px
        // band above and below, a 7% gap, and two columns on a wide page.
        renderer.setAttribute('max-column-count', '1')
        renderer.setAttribute('max-inline-size', Math.round(cfg.width / dpr) + 'px')
        renderer.setAttribute('max-block-size', Math.round(cfg.height / dpr) + 'px')
        // The gap, halved. The paginator's grid puts `minmax(half-gap, 1fr)` and then another
        // `half-gap` on each side of the column, and with the column allowed the full width of
        // the page the `1fr` collapses to its own minimum - so each side ends up carrying two
        // half-gaps, and the whole gap is laid out twice over.
        // The margins are in the system's pixels and the width in this WebView's own
        const sides = Math.max(0, Math.min(30, (cfg.sidesPx || 0) / cssScale(cfg) * dpr / 2 / cfg.width * 100))
        renderer.setAttribute('gap', sides.toFixed(2) + '%')
        renderer.setAttribute('margin', Math.round((cfg.bandPx || 0) / cssScale(cfg)) + 'px')
        applyStyles()

        await renderer.goTo({ index: 0, anchor: 0 })
        await painted()
        // Where the open went: reading the book across the bridge, foliate parsing its package
        // and contents, and laying out and drawing the first section
        const ms = {
            fetch: Math.round(fetched - started),
            parse: Math.round(parsed - fetched),
            first: Math.round(performance.now() - parsed),
        }
        log('open: ' + view.book.sections.length + ' sections, page '
            + document.documentElement.clientWidth + 'x' + document.documentElement.clientHeight
            + ' at dpr ' + dpr + ', ms ' + JSON.stringify(ms))
        return { sections: view.book.sections.length, ms }
    },

    /**
     * Lays every section out in turn and counts its pages.
     *
     * This is the only way to a real page count: the paginator knows how many pages a section
     * holds only once it has columnised it. `pages` counts two blank pages either side of the
     * text, which is why they come off here.
     *
     * Nothing is drawn on the way - see laidOut() for why the count needs no frame - which
     * roughly halves the walk. And while each section is laid out, the contents entries that
     * point inside it are landed on, so toc() needs no walk of its own; loading every section
     * again for them took as long as this whole walk.
     *
     * With `profile` it also says where each section's time went, for the benchmark: `load` is
     * foliate reading the section out of the zip and rewriting its links to blob URLs, `parse`
     * the iframe navigating to it and parsing it, `layout` the paginator columnising it,
     * `fonts` the wait for its web fonts, and `toc` landing on its contents entries.
     */
    async index({ profile } = {}) {
        const renderer = view.renderer
        const count = view.book.sections.length
        const pages = []
        const times = profile ? [] : null
        const { toc, inside } = contentsEntries()
        const entriesIn = new Map()
        for (const item of inside) {
            const list = entriesIn.get(item.target.index)
            if (list) list.push(item)
            else entriesIn.set(item.target.index, [item])
        }
        let loadedAt = 0
        const onLoad = () => { loadedAt = performance.now() }
        if (profile) view.addEventListener('load', onLoad)
        for (let i = 0; i < count; i++) {
            const section = view.book.sections[i]
            const load = section.load
            let readAt = 0
            if (profile) {
                loadedAt = 0
                section.load = async () => {
                    try {
                        return await load.call(section)
                    } finally {
                        readAt = performance.now()
                    }
                }
            }
            const started = performance.now()
            try {
                await renderer.goTo({ index: i, anchor: 0 })
                const shown = performance.now()
                await laidOut()
                pages.push(Math.max(1, (renderer.pages || 3) - 2))
                const counted = performance.now()
                // Within the section on screen, so each of these only scrolls it
                for (const { entry, target } of entriesIn.get(i) || []) {
                    try {
                        entry.fraction = await landOn(target)
                    } catch (e) {
                        // the entry keeps the start of its section
                    }
                }
                if (profile) {
                    // The section on screen when the walk began is not loaded again
                    const read = readAt || started
                    const loaded = loadedAt || read
                    times.push({
                        load: Math.round(read - started),
                        parse: Math.round(loaded - read),
                        layout: Math.round(shown - loaded),
                        fonts: Math.round(counted - shown),
                        toc: Math.round(performance.now() - counted),
                    })
                }
            } catch (e) {
                // A section that will not lay out still has to occupy a page, or every page after
                // it would be numbered wrongly.
                log('section ' + i + ' did not lay out: ' + e)
                pages.push(1)
                if (profile) times.push({ failed: Math.round(performance.now() - started) })
            } finally {
                if (profile) section.load = load
            }
        }
        if (profile) view.removeEventListener('load', onLoad)
        walkedToc = { layout: layoutKey(), toc }
        return profile ? { pages, profile: times } : { pages }
    },

    /**
     * Puts the book on one page of one section, and says how much text that page holds.
     *
     * The count is what lets Librera tell a page that was drawn before it was ready from a page
     * that is simply blank - the end of a chapter - and redraw only the first.
     */
    async goTo({ index, fraction }) {
        const since = relocateCount
        await view.renderer.goTo({ index, anchor: fraction })
        await painted()
        // Until a section's fonts are in, its text is laid out but paints as nothing: a capture
        // then is the background alone, or the headings alone when their font came first. Every
        // section opens with this, as each is a new document. Laid out in the fallback font until
        // now, the section may also have paginated differently, so the page is gone to again.
        if (await loadFonts()) {
            await view.renderer.goTo({ index, anchor: fraction })
            await painted()
        }
        // The count has to describe the page this call landed on, and `visible` only becomes that
        // page's range when the paginator relocates - which it does after the frames above, not
        // before them. Read without this wait it is the previous page's range, or null on the
        // first move, and either way a page full of text reports 0 characters. Librera uses the
        // count to tell a page drawn before it was ready from one that is genuinely the blank end
        // of a chapter, so a wrong 0 there is a blank page it never redraws.
        await relocated(since)
        return { chars: visible ? String(visible).length : 0 }
    },

    /**
     * Waits for a re-columnisation to finish, after the page size changed - to `width` and
     * `height`, when they are given.
     */
    async settle({ width, height }) {
        const sized = !width || !height || await resized(width, height)
        if (!sized) log('still ' + layoutKey() + ', not ' + width + 'x' + height + ' device pixels')
        // A page drawn blank is drawn again after this; a picture is the likeliest thing missing
        const images = await decodeImages()
        await painted()
        await painted()
        return { images, sized }
    },

    /**
     * The exact place the book is, as a CFI.
     *
     * foliate keeps one on `view.lastLocation` for every relocate, so this costs nothing beyond
     * reading it.
     */
    async location() {
        const last = view ? view.lastLocation : null
        return { cfi: last && last.cfi ? String(last.cfi) : '' }
    },

    /**
     * Puts the book where a CFI points and says where that turned out to be.
     *
     * The section and the fraction are what Librera's own page index turns back into a page
     * number, the same pair `goTo` takes - so a place written on one device at one font size
     * finds its words again at any other.
     */
    async resolve({ cfi }) {
        const target = view.resolveNavigation(cfi)
        if (!target || typeof target.index !== 'number') {
            return { index: -1 }
        }
        return { index: target.index, fraction: await landOn(target) }
    },

    /**
     * The rectangles a CFI covers on the page now shown.
     *
     * This is what draws a highlight the reader made earlier: the CFI is resolved back to the
     * characters it was taken from, and those characters are wherever this layout has put them.
     * Empty when the CFI is in another section or on another page, which is the usual answer.
     */
    async rects({ cfi }) {
        const target = view.resolveNavigation(cfi)
        const current = contents()
        if (!target || !current || current.index !== target.index) {
            return { rects: [] }
        }
        const doc = current.doc
        const range = typeof target.anchor === 'function' ? target.anchor(doc) : null
        if (!range || typeof range.getClientRects !== 'function') {
            return { rects: [] }
        }
        const offset = frameOffset(doc)
        if (!offset) {
            return { rects: [] }
        }
        const size = pageSize()
        const rects = []
        // Of the text alone: for a range over several paragraphs the browser adds the box of each
        // whole paragraph to those of its lines, and the mark was drawn over that as well
        const part = doc.createRange()
        for (const { node, from, to } of textIn(range)) {
            part.setStart(node, from)
            part.setEnd(node, to)
            for (const rect of part.getClientRects()) {
                // The space a line wraps on can have a box of no width, and a line drawn in it a dot
                if (rect.width <= 0 || !onPage(rect, offset, size)) continue
                const box = normalize(rect, offset, size)
                if (box) rects.push(box)
            }
        }
        part.detach && part.detach()
        return { rects }
    },

    /**
     * A CFI for the characters under a selection, so a mark made now is found again later.
     *
     * The selection arrives as rectangles of this page, because that is what Librera selects
     * with - its own word boxes, not the browser's selection. Those boxes came from the
     * characters the browser laid out there, so asking the browser which character is at a point
     * inside the first box and inside the last gives back the same range the reader dragged over.
     *
     * Empty when the points land outside the section, which happens when the page has moved on
     * since the selection was made.
     */
    async cfiAt({ rects }) {
        const current = contents()
        if (!current || !rects || !rects.length) {
            return { cfi: '' }
        }
        const doc = current.doc
        const offset = frameOffset(doc)
        if (!offset) {
            return { cfi: '' }
        }
        const size = pageSize()
        // Back from a fraction of the page into the section's own pixels
        const toPoint = (x, y) => ({ x: x * size.width - offset.left, y: y * size.height - offset.top })
        const first = rects[0]
        const last = rects[rects.length - 1]
        // A hair inside each edge: exactly on it the browser may answer with the neighbour
        const start = toPoint(first.l + 0.0005, (first.t + first.b) / 2)
        const end = toPoint(last.r - 0.0005, (last.t + last.b) / 2)

        const caret = (point) => {
            if (doc.caretRangeFromPoint) {
                return doc.caretRangeFromPoint(point.x, point.y)
            }
            if (doc.caretPositionFromPoint) {
                const position = doc.caretPositionFromPoint(point.x, point.y)
                if (!position) return null
                const range = doc.createRange()
                range.setStart(position.offsetNode, position.offset)
                range.setEnd(position.offsetNode, position.offset)
                return range
            }
            return null
        }

        const from = caret(start)
        const to = caret(end)
        if (!from || !to) {
            return { cfi: '' }
        }
        const range = doc.createRange()
        try {
            range.setStart(from.startContainer, from.startOffset)
            range.setEnd(to.endContainer, to.endOffset)
            if (range.collapsed) {
                // The end landed before the start - the selection runs the other way round
                range.setStart(to.startContainer, to.startOffset)
                range.setEnd(from.endContainer, from.endOffset)
            }
        } catch (e) {
            return { cfi: '' }
        }
        const cfi = view.getCFI(current.index, range)
        return { cfi: cfi ? String(cfi) : '' }
    },

    async words() {
        return collectWords()
    },

    async text() {
        return collectText()
    },

    async links() {
        return collectLinks()
    },

    /**
     * The text and the words of several pages, for TTS to read ahead of itself while this
     * WebView still answers: in the background its renderer is throttled and then frozen.
     *
     * Nothing is drawn, so nothing waits for frames. The words are measured from the layout,
     * which reading their rectangles brings up to date, and the paginator scrolls to an anchor
     * synchronously - so each page costs its section's load, if it is a new one, and the
     * measuring.
     */
    async pages({ pages }) {
        const out = []
        for (const { index, fraction } of pages || []) {
            try {
                await view.renderer.goTo({ index, anchor: fraction })
                // Measured in the fallback font, a page's text and word boxes are not the page
                // that is drawn, so the fonts go in first and the page is found again in them
                if (await loadFonts()) {
                    await view.renderer.goTo({ index, anchor: fraction })
                }
                out.push({ text: collectText(), words: collectWords() })
            } catch (e) {
                log('page ' + index + '/' + fraction + ' did not lay out: ' + e)
                out.push(null)
            }
        }
        return { pages: out }
    },

    /**
     * The table of contents, each entry resolved to the section and fraction it points at so
     * Librera can turn it into a page number through the index it already has.
     *
     * An entry with a #fragment points somewhere inside its section, and where that is depends
     * on the layout, so the book is taken there to see. Without it every chapter of an FB2 - one
     * section holding the whole book - would open the first page.
     *
     * After an index walk at this page size there is nothing left to do: the walk landed on the
     * entries while it had each section laid out, so this answers at once instead of loading
     * every section of the book a second time.
     */
    async toc() {
        if (walkedToc && walkedToc.layout === layoutKey()) {
            return { toc: walkedToc.toc }
        }
        const { toc, inside } = contentsEntries()
        // Section by section, so each is laid out once however many entries point into it
        inside.sort((a, b) => a.target.index - b.target.index)
        for (const { entry, target } of inside) {
            try {
                entry.fraction = await landOn(target)
            } catch (e) {
                // the entry keeps the start of its section
            }
        }
        return { toc }
    },
}

// Librera waits for this before it asks for anything
window.librera.ready()
