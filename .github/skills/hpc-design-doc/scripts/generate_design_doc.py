#!/usr/bin/env python3
"""Generate an HPC-DME Word design document from a Spec Kit feature's spec.md and plan.md.

The document is built from doc/development/DME Design Doc Template.docx (title page, version
history, table of contents, header, styles) and is fully regenerated on every run. The spec and
plan are the source of truth; never edit the generated .docx by hand. Each run appends a row to
the Version History table, keeping the rows (including approvals) of the previous version.

Usage:
    python generate_design_doc.py --feature-dir specs/HPCDATAMGM-1234 [--description "..."]
"""

import argparse
import copy
import datetime
import re
import subprocess
import sys
from pathlib import Path

from docx import Document
from docx.opc.constants import RELATIONSHIP_TYPE as RT
from docx.oxml import OxmlElement, parse_xml
from docx.oxml.ns import nsdecls, qn
from docx.shared import Inches, Pt
from markdown_it import MarkdownIt

REPO_ROOT = Path(__file__).resolve().parents[4]
TEMPLATE = REPO_ROOT / "doc/development/DME Design Doc Template.docx"
OUT_DIR = REPO_ROOT / "doc/development"
TEMPLATE_TITLE_PLACEHOLDER = "Design Doc Title"
TABLE_STYLE = "Grid Table 4 Accent 1"
CODE_FONT = "Consolas"
JIRA_URL = "https://tracker.nci.nih.gov/browse/"
NOT_APPLICABLE = "Not applicable."
MAX_HEADING_LEVEL = 4
TOC_LEVELS = 3

KEY_RE = re.compile(r"HPCDATAMGM-\d+")
ANNOTATION_RE = re.compile(r"\s*\*\([^)]*\)\*\s*$")
HEADING_RE = re.compile(r"^ {0,3}(#{1,6})\s+(.*?)\s*#*\s*$")
FENCE_RE = re.compile(r"^ {0,3}(`{3,}|~{3,})(.*)$")
TITLE_PREFIX_RE = re.compile(r"^(Feature Specification|Implementation Plan)\s*:\s*", re.I)


# --------------------------------------------------------------------------------------------- #
# Markdown sections
# --------------------------------------------------------------------------------------------- #


def normalize(title):
    return re.sub(r"\s+", " ", ANNOTATION_RE.sub("", title)).strip().lower()


def comment_start(line):
    """Return the index of the first `<!--` outside inline code spans, or -1."""
    i = 0
    while i < len(line):
        if line[i] == "`":
            run = len(line[i:]) - len(line[i:].lstrip("`"))
            close = re.compile(rf"(?<!`)`{{{run}}}(?!`)").search(line, i + run)
            i = close.end() if close else i + run
            continue
        if line.startswith("<!--", i):
            return i
        i += 1
    return -1


def strip_comments(line, in_comment):
    """Remove HTML comment text from one line; return (line, still inside a comment)."""
    out = []
    while line:
        if in_comment:
            end = line.find("-->")
            if end < 0:
                return "".join(out), True
            line, in_comment = line[end + 3:], False
        else:
            start = comment_start(line)
            if start < 0:
                out.append(line)
                break
            out.append(line[:start])
            line, in_comment = line[start + 4:], True
    return "".join(out), in_comment


class MarkdownDoc:
    """A markdown file split into sections addressable by heading title."""

    def __init__(self, path):
        self.path = path
        self.text = path.read_text(encoding="utf-8") if path.is_file() else ""
        lines, heads, fence, in_comment = [], [], None, False
        for line in self.text.splitlines():
            if fence is None:
                # Template guidance in HTML comments is dropped, but only outside code blocks.
                stripped, in_comment = strip_comments(line, in_comment)
                if not stripped.strip() and stripped != line:
                    continue
                line = stripped
            fence_match = FENCE_RE.match(line)
            if fence_match:
                lines.append(line)
                marker, rest = fence_match.groups()
                if fence is None:
                    if not (marker[0] == "`" and "`" in rest):
                        fence = marker
                    continue
                # A fence closes only with the same character, at least as long, and nothing after it.
                if marker[0] == fence[0] and len(marker) >= len(fence) and not rest.strip():
                    fence = None
                continue
            match = None if fence else HEADING_RE.match(line)
            if match:
                level, title = len(match.group(1)), ANNOTATION_RE.sub("", match.group(2)).strip()
                line = f"{match.group(1)} {title}"
                heads.append((len(lines), level, title))
            lines.append(line)
        self.lines, self.heads = lines, heads
        self.sections = {}
        for n, (i, level, title) in enumerate(heads):
            end = next((j for j, lvl, _ in heads[n + 1:] if lvl <= level), len(lines))
            self.sections.setdefault(normalize(title), (level, "\n".join(lines[i + 1:end]).strip()))

    @property
    def title(self):
        h1 = next((t for _, lvl, t in self.heads if lvl == 1), "")
        return TITLE_PREFIX_RE.sub("", h1).strip()

    def section(self, *titles):
        """Return (level, body) of the first matching section with content, or None."""
        for title in titles:
            found = self.sections.get(normalize(title))
            if found and found[1]:
                return found
        return None

    def body(self):
        """The whole document without its H1."""
        lines = list(self.lines)
        if self.heads and self.heads[0][1] == 1:
            del lines[self.heads[0][0]]
        return "\n".join(lines).strip()


# --------------------------------------------------------------------------------------------- #
# Word helpers
# --------------------------------------------------------------------------------------------- #


def run_element(text, bold=False, italic=False, strike=False, code=False, hyperlink=False):
    run = OxmlElement("w:r")
    rpr = OxmlElement("w:rPr")
    if hyperlink:
        style = OxmlElement("w:rStyle")
        style.set(qn("w:val"), "Hyperlink")
        rpr.append(style)
    if code:
        fonts = OxmlElement("w:rFonts")
        for attr in ("w:ascii", "w:hAnsi", "w:cs"):
            fonts.set(qn(attr), CODE_FONT)
        rpr.append(fonts)
    for flag, tag in ((bold, "w:b"), (italic, "w:i"), (strike, "w:strike")):
        if flag:
            rpr.append(OxmlElement(tag))
    if code:
        size = OxmlElement("w:sz")
        size.set(qn("w:val"), "18")
        rpr.append(size)
    if len(rpr):
        run.append(rpr)
    if text == "\n":
        run.append(OxmlElement("w:br"))
    else:
        t = OxmlElement("w:t")
        t.set(qn("xml:space"), "preserve")
        t.text = text
        run.append(t)
    return run


def set_paragraph_text(paragraph, text):
    runs = paragraph.runs
    if not runs:
        paragraph.add_run(text)
        return
    runs[0].text = text
    for run in runs[1:]:
        run._r.getparent().remove(run._r)


def set_cell_text(cell, text):
    paragraphs = cell.paragraphs
    for extra in paragraphs[1:]:
        extra._p.getparent().remove(extra._p)
    set_paragraph_text(paragraphs[0], text)


def replace_text_in_part(element, old, new):
    for p in element.iter(qn("w:p")):
        texts = list(p.iter(qn("w:t")))
        joined = "".join(t.text or "" for t in texts)
        if old in joined:
            texts[0].text = joined.replace(old, new)
            for t in texts[1:]:
                t.text = ""


class Numbering:
    """Adds bullet and decimal list definitions to the document's numbering part."""

    def __init__(self, doc):
        self.root = doc.part.numbering_part.element
        abstract = self.root.findall(qn("w:abstractNum"))
        next_abstract = max([int(a.get(qn("w:abstractNumId"))) for a in abstract] + [0]) + 1
        self.next_num = max([int(n.get(qn("w:numId"))) for n in self.root.findall(qn("w:num"))] + [0]) + 1
        self.bullet_abstract = self._add_abstract(next_abstract, "bullet")
        self.decimal_abstract = self._add_abstract(next_abstract + 1, "decimal")
        self.bullet_num = self.new_num(self.bullet_abstract)

    def _add_abstract(self, abstract_id, kind):
        levels = []
        for lvl in range(9):
            if kind == "bullet":
                fmt, text = "bullet", ["\u2022", "\u25e6", "\u25aa"][lvl % 3]
            else:
                fmt, text = ["decimal", "lowerLetter", "lowerRoman"][lvl % 3], f"%{lvl + 1}."
            levels.append(
                f'<w:lvl w:ilvl="{lvl}"><w:start w:val="1"/><w:numFmt w:val="{fmt}"/>'
                f'<w:lvlText w:val="{text}"/><w:lvlJc w:val="left"/>'
                f'<w:pPr><w:ind w:left="{720 * (lvl + 1)}" w:hanging="360"/></w:pPr></w:lvl>'
            )
        element = parse_xml(
            f'<w:abstractNum {nsdecls("w")} w:abstractNumId="{abstract_id}">'
            f'<w:multiLevelType w:val="hybridMultilevel"/>{"".join(levels)}</w:abstractNum>'
        )
        current = self.root.findall(qn("w:abstractNum"))
        if current:
            current[-1].addnext(element)
        else:
            self.root.insert(0, element)
        return abstract_id

    def new_num(self, abstract_id, restart_level=None, start=1):
        num_id = self.next_num
        self.next_num += 1
        override = (
            f'<w:lvlOverride w:ilvl="{restart_level}"><w:startOverride w:val="{start}"/></w:lvlOverride>'
            if restart_level is not None
            else ""
        )
        element = parse_xml(
            f'<w:num {nsdecls("w")} w:numId="{num_id}"><w:abstractNumId w:val="{abstract_id}"/>{override}</w:num>'
        )
        cleanup = self.root.find(qn("w:numIdMacAtCleanup"))
        if cleanup is not None:
            cleanup.addprevious(element)
        else:
            self.root.append(element)
        return num_id


# --------------------------------------------------------------------------------------------- #
# Markdown -> Word rendering
# --------------------------------------------------------------------------------------------- #


class Renderer:
    def __init__(self, doc):
        self.doc = doc
        self.md = MarkdownIt("commonmark").enable(["table", "strikethrough"])
        self.numbering = Numbering(doc)
        self.counters = [0] * 9
        self.toc = []

    def heading(self, text, level, page_break=False):
        if level > MAX_HEADING_LEVEL:
            p = self.doc.add_paragraph()
            p._p.append(run_element(text, bold=True))
            return p
        p = self.doc.add_paragraph(style=f"Heading {level}")
        p.add_run(text)
        if page_break:
            p.paragraph_format.page_break_before = True
        self.counters[level - 1] += 1
        for i in range(level, len(self.counters)):
            self.counters[i] = 0
        if level <= TOC_LEVELS:
            self.toc.append((level, ".".join(str(c) for c in self.counters[:level]), text))
        return p

    def text(self, text, italic=False):
        p = self.doc.add_paragraph()
        p._p.append(run_element(text, italic=italic))
        return p

    def markdown(self, body, heading_level, source_level):
        """Render markdown; a source heading of source_level+1 becomes Word heading heading_level+1."""
        tokens = self.md.parse(body)
        lists = []
        quote = 0
        item_first_paragraph = False
        i = 0
        while i < len(tokens):
            tok = tokens[i]
            kind = tok.type
            if kind == "heading_open":
                level = heading_level + int(tok.tag[1:]) - source_level
                self.heading(self._plain(tokens[i + 1]), max(level, heading_level + 1))
                i += 3
                continue
            if kind == "bullet_list_open":
                lists.append(self.numbering.bullet_num)
            elif kind == "ordered_list_open":
                start = int((tok.attrs or {}).get("start", 1))
                lists.append(self.numbering.new_num(self.numbering.decimal_abstract, len(lists), start))
            elif kind in ("bullet_list_close", "ordered_list_close"):
                lists.pop()
            elif kind == "list_item_open":
                item_first_paragraph = True
            elif kind == "blockquote_open":
                quote += 1
            elif kind == "blockquote_close":
                quote -= 1
            elif kind == "paragraph_open":
                inline = tokens[i + 1]
                if lists:
                    p = self.doc.add_paragraph(style="List Paragraph")
                    depth = len(lists) - 1
                    if item_first_paragraph:
                        num_pr = p._p.get_or_add_pPr().get_or_add_numPr()
                        num_pr.get_or_add_ilvl().val = depth
                        num_pr.get_or_add_numId().val = lists[-1]
                        item_first_paragraph = False
                    else:
                        p.paragraph_format.left_indent = Inches(0.5 * (depth + 1))
                elif quote:
                    p = self.doc.add_paragraph(style="Quote")
                else:
                    p = self.doc.add_paragraph()
                self.inline(p, inline.children or [])
                i += 3
                continue
            elif kind in ("fence", "code_block"):
                self.code(tok.content)
            elif kind == "table_open":
                i = self.table(tokens, i)
                continue
            i += 1

    def _plain(self, inline):
        return "".join(c.content for c in (inline.children or []) if c.type in ("text", "code_inline"))

    def inline(self, paragraph, children):
        bold = italic = strike = 0
        link = None
        first_text = True
        for child in children:
            kind = child.type
            if kind == "strong_open":
                bold += 1
            elif kind == "strong_close":
                bold -= 1
            elif kind == "em_open":
                italic += 1
            elif kind == "em_close":
                italic -= 1
            elif kind == "s_open":
                strike += 1
            elif kind == "s_close":
                strike -= 1
            elif kind == "link_open":
                href = child.attrs.get("href", "")
                if re.match(r"^(https?|mailto):", href):
                    link = OxmlElement("w:hyperlink")
                    link.set(qn("r:id"), paragraph.part.relate_to(href, RT.HYPERLINK, is_external=True))
                    paragraph._p.append(link)
            elif kind == "link_close":
                link = None
            elif kind in ("text", "code_inline", "softbreak", "hardbreak", "image"):
                if kind == "softbreak":
                    content = " "
                elif kind == "hardbreak":
                    content = "\n"
                elif kind == "image":
                    content = child.content or "[image]"
                else:
                    content = child.content
                if first_text and kind == "text":
                    content = re.sub(r"^\[[xX]\] ", "\u2611 ", re.sub(r"^\[ \] ", "\u2610 ", content))
                first_text = False
                target = link if link is not None else paragraph._p
                target.append(
                    run_element(
                        content,
                        bold=bool(bold),
                        italic=bool(italic),
                        strike=bool(strike),
                        code=kind == "code_inline",
                        hyperlink=link is not None,
                    )
                )

    def code(self, content):
        for line in content.rstrip("\n").split("\n"):
            p = self.doc.add_paragraph()
            shading = OxmlElement("w:shd")
            shading.set(qn("w:val"), "clear")
            shading.set(qn("w:color"), "auto")
            shading.set(qn("w:fill"), "F2F2F2")
            p._p.get_or_add_pPr().append(shading)
            p.paragraph_format.space_before = Pt(0)
            p.paragraph_format.space_after = Pt(0)
            p._p.append(run_element(line, code=True))
        self.doc.add_paragraph()

    def table(self, tokens, i):
        rows, row, header_rows, in_head = [], None, 0, False
        while tokens[i].type != "table_close":
            tok = tokens[i]
            if tok.type == "thead_open":
                in_head = True
            elif tok.type == "thead_close":
                in_head = False
            elif tok.type == "tr_open":
                row = []
            elif tok.type == "tr_close":
                rows.append(row)
                header_rows += 1 if in_head else 0
            elif tok.type == "inline":
                row.append(tok.children or [])
            i += 1
        columns = max(len(r) for r in rows)
        table = self.doc.add_table(rows=len(rows), cols=columns)
        table.style = TABLE_STYLE
        look = table._tbl.tblPr.find(qn("w:tblLook"))
        if look is not None:
            look.set(qn("w:val"), "0420" if header_rows else "0400")
            look.set(qn("w:firstColumn"), "0")
            look.set(qn("w:firstRow"), "1" if header_rows else "0")
        for r, cells in enumerate(rows):
            for c in range(columns):
                if c < len(cells):
                    self.inline(table.cell(r, c).paragraphs[0], cells[c])
        self.doc.add_paragraph()
        return i + 1


# --------------------------------------------------------------------------------------------- #
# Document assembly
# --------------------------------------------------------------------------------------------- #


def find_output(key, title, output):
    if output:
        return Path(output).resolve()
    pattern = re.compile(rf"^{re.escape(key)}(?!\d)")
    existing = sorted(p for p in OUT_DIR.glob(f"{key}*.docx") if pattern.match(p.name))
    if len(existing) > 1:
        sys.exit(f"ERROR: several design docs exist for {key}: {[str(p) for p in existing]}; use --output")
    if existing:
        return existing[0]
    safe_title = re.sub(r'[\\/:*?"<>|]+', "-", title).strip()
    return OUT_DIR / f"{key} - {safe_title}.docx"


def history_table(doc):
    for table in doc.tables:
        if table.rows and table.rows[0].cells[0].text.strip() == "Version Number":
            return table
    sys.exit("ERROR: Version History table not found")


def previous_history(path):
    if not path.exists():
        return []
    rows = history_table(Document(str(path))).rows[1:]
    return [[c.text.strip() for c in row.cells] for row in rows if any(c.text.strip() for c in row.cells)]


def next_version(history):
    if not history:
        return "1.0"
    match = re.match(r"^(\d+)\.(\d+)$", history[-1][0])
    return f"{match.group(1)}.{int(match.group(2)) + 1}" if match else f"1.{len(history)}"


def write_history(doc, rows):
    table = history_table(doc)
    prototype = table.rows[1]._tr
    while len(table.rows) - 1 < len(rows):
        table._tbl.append(copy.deepcopy(prototype))
    for r, values in enumerate(rows, start=1):
        for c, value in enumerate(values[: len(table.columns)]):
            set_cell_text(table.cell(r, c), value)


def fill_title_page(doc, title, version, date_text):
    for p in doc.paragraphs:
        if p.style.name == "Title" and p.text.strip() == "Title":
            set_paragraph_text(p, title)
        elif p.text.startswith("Version ") and len(p.runs) >= 2:
            p.runs[1].text = version
            for run in p.runs[2:]:
                run.text = ""
        elif p.text.strip() == "Date":
            set_paragraph_text(p, date_text)
        elif p.style.name.startswith("Heading"):
            break


def clear_body_from(doc, heading_text):
    body = doc.element.body
    start = next(p._p for p in doc.paragraphs if p.style.name == "Heading 1" and p.text.strip() == heading_text)
    remove = False
    for child in list(body):
        if child is start:
            remove = True
        if remove and child.tag != qn("w:sectPr"):
            body.remove(child)


def rebuild_toc(doc, entries):
    """Replace the template's cached TOC entries; Word refreshes them (with page numbers) on open."""
    sdt = next(
        s for s in doc.element.body.iter(qn("w:sdt"))
        if any("TOC" in (t.text or "") for t in s.iter(qn("w:instrText")))
    )
    content = sdt.find(qn("w:sdtContent"))
    for p in content.findall(qn("w:p"))[1:]:
        content.remove(p)

    def field_run(kind=None, instr=None):
        run = OxmlElement("w:r")
        if kind:
            char = OxmlElement("w:fldChar")
            char.set(qn("w:fldCharType"), kind)
            run.append(char)
        else:
            text = OxmlElement("w:instrText")
            text.set(qn("xml:space"), "preserve")
            text.text = instr
            run.append(text)
        return run

    def entry_paragraph(style):
        p = OxmlElement("w:p")
        ppr = OxmlElement("w:pPr")
        pstyle = OxmlElement("w:pStyle")
        pstyle.set(qn("w:val"), style)
        ppr.append(pstyle)
        p.append(ppr)
        content.append(p)
        return p

    entries = [(1, "", "Version History")] + entries
    for n, (level, number, text) in enumerate(entries):
        p = entry_paragraph(f"TOC{level}")
        if n == 0:
            p.append(field_run("begin"))
            p.append(field_run(instr=f' TOC \\o "1-{TOC_LEVELS}" \\h \\z \\u '))
            p.append(field_run("separate"))
        p.append(run_element(f"{number}  {text}" if number else text))
    entry_paragraph("TOC1").append(field_run("end"))


def finalize_settings(doc):
    settings = doc.settings.element
    # The template has track changes on; Word would record the generated content and the TOC
    # refresh as revisions.
    for track in settings.findall(qn("w:trackRevisions")):
        settings.remove(track)
    update = settings.find(qn("w:updateFields"))
    if update is None:
        update = OxmlElement("w:updateFields")
        anchor = next(
            (settings.find(qn(t)) for t in ("w:hdrShapeDefaults", "w:footnotePr", "w:endnotePr", "w:compat")
             if settings.find(qn(t)) is not None),
            None,
        )
        if anchor is not None:
            anchor.addprevious(update)
        else:
            settings.append(update)
    update.set(qn("w:val"), "true")


def git_user():
    try:
        return subprocess.run(["git", "config", "user.name"], capture_output=True, text=True, check=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        return ""


def build(args):
    feature_dir = Path(args.feature_dir)
    if not feature_dir.is_dir() and (REPO_ROOT / feature_dir).is_dir():
        feature_dir = REPO_ROOT / feature_dir
    spec = MarkdownDoc(feature_dir / "spec.md")
    plan = MarkdownDoc(feature_dir / "plan.md")
    if not spec.text:
        sys.exit(f"ERROR: {feature_dir / 'spec.md'} not found")
    if not plan.text:
        sys.exit(f"ERROR: {feature_dir / 'plan.md'} not found; run /speckit-plan first")
    key_match = KEY_RE.search(feature_dir.resolve().name) or KEY_RE.search(spec.text)
    if not key_match:
        sys.exit("ERROR: cannot determine the Jira key (HPCDATAMGM-<id>)")
    key, title = key_match.group(0), spec.title or plan.title
    output = find_output(key, title, args.output)
    if output.resolve() == Path(args.template).resolve():
        sys.exit(f"ERROR: output {output} is the design doc template; choose a different --output")
    feature_rel = f"specs/{feature_dir.resolve().name}"

    history = previous_history(output)
    version = next_version(history)
    today = datetime.date.today()
    description = args.description or (
        "Initial version generated from spec.md and plan.md" if not history else "Regenerated from spec.md and plan.md"
    )
    history.append([version, args.author or git_user(), today.strftime("%m/%d/%Y"), "", "", description])

    doc = Document(str(args.template))
    fill_title_page(doc, f"{key}: {title}", version, today.strftime("%B %d, %Y").replace(" 0", " "))
    write_history(doc, history)
    for rel in doc.part.rels.values():
        if rel.reltype in (RT.HEADER, RT.FOOTER):
            replace_text_in_part(rel.target_part.element, TEMPLATE_TITLE_PLACEHOLDER, f"{key}: {title}")
    clear_body_from(doc, "Introduction")

    out = Renderer(doc)

    def section(heading, level, source, titles, fallback=NOT_APPLICABLE):
        out.heading(heading, level)
        found = source.section(*titles)
        if found:
            out.markdown(found[1], level, found[0])
        else:
            out.text(fallback, italic=True)

    out.heading("Introduction", 1, page_break=True)
    out.heading("Purpose of this document", 2)
    out.markdown(
        f"This document describes the design for {title}. The requirements are tracked in Jira "
        f"[{key}]({JIRA_URL}{key}).\n\n"
        f"*This document is generated from the feature specification and implementation plan in "
        f"`{feature_rel}/` (`spec.md`, `plan.md`), which are the source of truth. Do not edit it "
        f"directly; update the spec or plan and regenerate it.*",
        2, 2,
    )
    section("Background", 2, spec, ["Background"])
    section("Scope", 2, spec, ["Scope"])
    section("Assumptions", 2, spec, ["Assumptions"], fallback="None.")
    section("Constraints", 2, spec, ["Tech Notes", "Constraints"], fallback="None.")

    out.heading("Architecture Design", 1)
    section("Hardware Architecture", 2, plan, ["Hardware Architecture"], fallback="No hardware changes.")
    section("Software Architecture", 2, plan, ["Software Architecture"])

    out.heading("Software Design", 1)
    section("Overview", 2, plan, ["Summary"])
    section("Detailed Design", 2, plan, ["Detailed Design"])
    section("API Design", 2, plan, ["API Design"], fallback="No API changes.")
    section("User Interface Design", 2, plan, ["User Interface Design"], fallback="No user interface changes.")
    section("System Integration", 2, plan, ["System Integration"])
    for extra in (
        "Failure Handling & Recovery",
        "Security",
        "Configuration & Deployment",
        "Rollout, Rollback & Coexistence",
    ):
        if plan.section(extra):
            section(extra, 2, plan, [extra])

    out.heading("Database Design", 1)
    section("Database Objects", 2, plan, ["Database Objects"], fallback="No database changes.")
    section("Stored Programs", 2, plan, ["Stored Programs"], fallback="No stored program changes.")
    if plan.section("Migration Scripts"):
        section("Migration Scripts", 2, plan, ["Migration Scripts"])

    out.heading("Appendix", 1)
    data_model = MarkdownDoc(feature_dir / "data-model.md")
    if data_model.body():
        out.heading("Data Model", 2)
        out.markdown(data_model.body(), 2, 1)
    contracts_dir = feature_dir / "contracts"
    contracts = sorted(p for p in contracts_dir.glob("*") if p.is_file()) if contracts_dir.is_dir() else []
    for contract in contracts:
        body = MarkdownDoc(contract).body() if contract.suffix == ".md" else ""
        if body:
            out.heading(f"Contract: {contract.stem}", 2)
            out.markdown(body, 2, 1)
    out.heading("References", 2)
    references = [f"- Jira: [{key}]({JIRA_URL}{key})"]
    for name in ("spec.md", "plan.md", "research.md", "data-model.md", "quickstart.md", "tasks.md"):
        if (feature_dir / name).is_file():
            references.append(f"- `{feature_rel}/{name}`")
    references += [f"- `{feature_rel}/contracts/{c.name}`" for c in contracts]
    out.markdown("\n".join(references), 2, 2)

    rebuild_toc(doc, out.toc)
    finalize_settings(doc)
    props = doc.core_properties
    props.title, props.subject, props.keywords = f"{key}: {title}", "Design Document", key
    props.last_modified_by = args.author or git_user()
    props.modified = datetime.datetime.now()

    output.parent.mkdir(parents=True, exist_ok=True)
    doc.save(str(output))
    try:
        shown = output.relative_to(REPO_ROOT)
    except ValueError:
        shown = output
    print(f"OUTPUT={shown}")
    print(f"VERSION={version}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--feature-dir", required=True, help="Spec Kit feature directory, e.g. specs/HPCDATAMGM-1234")
    parser.add_argument("--template", default=str(TEMPLATE), help="Word design doc template")
    parser.add_argument("--output", help="Output .docx (default: doc/development/<key> - <title>.docx)")
    parser.add_argument("--author", help="Version History 'Implemented By' (default: git config user.name)")
    parser.add_argument("--description", help="Version History 'Description of Change'")
    build(parser.parse_args())


if __name__ == "__main__":
    main()
