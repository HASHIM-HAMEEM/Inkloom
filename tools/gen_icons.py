#!/usr/bin/env python3
"""Generate AppIcons.kt (Compose ImageVectors) from Lucide SVG sources (ISC licence).

Every icon is a 24x24 stroke icon. We emit the original path data and let Compose parse it
lazily, so the APK carries only the icons the app actually uses and no icon library.
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

SRC = Path('/home/ubuntu/notepad-redesign-v2/lucide/lucide-main/icons')
OUT = Path(sys.argv[1]) if len(sys.argv) > 1 else Path('AppIcons.kt')

ICONS = """
Plus=plus Search=search Palette=palette Copy=copy Back=arrow-left ChevronLeft=chevron-left ChevronRight=chevron-right
ChevronDown=chevron-down ChevronUp=chevron-up MoreVertical=ellipsis-vertical More=ellipsis Edit=pencil Close=x List=list
Share=share Grid=layout-grid NotebookPen=notebook-pen Notebook=notebook NotebookText=notebook-text Library=library-big
Cloud=cloud CloudOff=cloud-off CloudCheck=cloud-check CloudUpload=cloud-upload Book=book-open BookText=book-open-text
SpellCheck=spell-check FileText=file-text FilePlus=file-plus FileUp=file-up FileDown=file-down FileImage=file-image
FileArchive=file-archive PanelLeft=panel-left PanelLeftClose=panel-left-close PanelLeftOpen=panel-left-open Image=image
ImagePlus=image-plus FolderOpen=folder-open Folder=folder FolderPlus=folder-plus Trash=trash Check=check
Bookmark=bookmark BookmarkPlus=bookmark-plus BookmarkCheck=bookmark-check Archive=archive ArchiveRestore=archive-restore
ZoomIn=zoom-in ZoomOut=zoom-out Undo=undo-2 Redo=redo-2 Sliders=sliders-horizontal Languages=languages Pointer=pointer
Hand=hand Type=type Tag=tag Swap=arrow-left-right Strikethrough=strikethrough Underline=underline Bold=bold Italic=italic
Ruler=ruler Stop=square StickyNote=sticky-note Gauge=gauge Sort=arrow-up-down SearchX=search-x RotateCw=rotate-cw
Pin=pin PinOff=pin-off Play=play Pause=pause Mic=mic MicOff=mic-off Menu=menu CornerDownLeft=corner-down-left Feather=feather
LassoSelect=lasso-select Lasso=lasso Highlighter=highlighter Signature=signature Spline=spline Scan=scan-line
ScanText=scan-text Rectangle=rectangle-horizontal CopyPlus=copy-plus Eraser=eraser Shapes=shapes Brush=brush
PenLine=pen-line Pen=pen Pencil=pencil PenTool=pen-tool Wand=wand-sparkles Paperclip=paperclip User=circle-user
LogOut=log-out LogIn=log-in Key=key-round Lock=lock Unlock=lock-open Shield=shield-check Sparkles=sparkles
Settings=settings Settings2=settings-2 Sun=sun Moon=moon SunMoon=sun-moon Star=star Clock=clock History=rotate-ccw-clock
Timer=timer Maximize=maximize-2 Minimize=minimize-2 Expand=expand Layers=layers Columns=columns-2
SplitView=square-split-horizontal Refresh=refresh-cw Download=download Upload=upload Info=info Alert=triangle-alert
CircleCheck=circle-check CircleAlert=circle-alert WifiOff=wifi-off Link=link Mail=mail Eye=eye EyeOff=eye-off
Rows=rows-3 LayoutList=layout-list ArrowRight=arrow-right ArrowUp=arrow-up ArrowDown=arrow-down Minus=minus
PaintBucket=paint-bucket Circle=circle Square=square Triangle=triangle TextSelect=square-dashed-text Scissors=scissors
Paste=clipboard-paste Move=move Camera=camera Package=package ExternalLink=external-link Hash=hash Rewind=rewind
FastForward=fast-forward SkipBack=skip-back SkipForward=skip-forward Volume=volume-2 Record=circle-dot
AudioLines=audio-lines Grip=grip-vertical GripHorizontal=grip-horizontal Home=house Inbox=inbox Calendar=calendar
Filter=list-filter Text=text-cursor AlignLeft=text-align-start Baseline=baseline Pipette=pipette Grid3=grid-3x3 SquareDashed=square-dashed
Crop=crop Keyboard=keyboard Globe=globe Smartphone=smartphone Tablet=tablet BookMarked=book-bookmark Quote=quote
Heading=heading ListChecks=list-checks Replace=replace TextSearch=text-search FileSearch=file-search ListOrdered=list-ordered
Save=save CloudDownload=cloud-download UserRound=user-round BadgeCheck=badge-check ArrowUpRight=arrow-up-right
Help=circle-question-mark Zap=zap NotebookTabs=notebook-tabs BookCopy=book-copy Layers2=layers-2 InsertPage=between-horizontal-start
CirclePlus=circle-plus SquarePen=square-pen LayoutTemplate=layout-template Sticker=sticker Waypoints=waypoints
MoveHorizontal=move-horizontal Contrast=contrast Droplet=droplet Highlight=highlighter RotateCcw=rotate-ccw
SquareMousePointer=square-mouse-pointer MousePointer=mouse-pointer-2 Fingerprint=fingerprint-pattern Server=server
Database=database AtSign=at-sign SendHorizontal=send-horizontal Bell=bell Infinity=infinity GalleryVertical=gallery-vertical
PanelRight=panel-right PanelTop=panel-top PanelBottom=panel-bottom Scroll=scroll-text
SquareStack=square-stack ClipboardList=clipboard-list Ellipse=circle-dashed Lightbulb=lightbulb GraduationCap=graduation-cap
Microscope=microscope Calculator=calculator FlaskConical=flask-conical Atom=atom Landmark=landmark Music=eighth-notes
Code=code-xml Briefcase=briefcase Heart=heart Leaf=leaf Brain=brain Globe2=earth Palette2=swatch-book
"""

def num(v):
    return float(v)

def fmt(x):
    s = ('%.3f' % x).rstrip('0').rstrip('.')
    return s if s not in ('-0', '') else '0'

def element_to_path(el):
    tag = el.tag.split('}')[-1]
    a = el.attrib
    if tag == 'path':
        return a['d']
    if tag == 'line':
        return f"M{a['x1']} {a['y1']}L{a['x2']} {a['y2']}"
    if tag in ('polyline', 'polygon'):
        pts = re.findall(r'-?[\d.]+', a['points'])
        pairs = list(zip(pts[0::2], pts[1::2]))
        d = 'M' + ' '.join(f'{x} {y}' for x, y in pairs[:1]) + ''.join(f'L{x} {y}' for x, y in pairs[1:])
        return d + ('Z' if tag == 'polygon' else '')
    if tag == 'circle':
        cx, cy, r = num(a['cx']), num(a['cy']), num(a['r'])
        return (f"M{fmt(cx - r)} {fmt(cy)}a{fmt(r)} {fmt(r)} 0 1 0 {fmt(2 * r)} 0"
                f"a{fmt(r)} {fmt(r)} 0 1 0 {fmt(-2 * r)} 0Z")
    if tag == 'ellipse':
        cx, cy, rx, ry = num(a['cx']), num(a['cy']), num(a['rx']), num(a['ry'])
        return (f"M{fmt(cx - rx)} {fmt(cy)}a{fmt(rx)} {fmt(ry)} 0 1 0 {fmt(2 * rx)} 0"
                f"a{fmt(rx)} {fmt(ry)} 0 1 0 {fmt(-2 * rx)} 0Z")
    if tag == 'rect':
        x, y = num(a.get('x', 0)), num(a.get('y', 0))
        w, h = num(a['width']), num(a['height'])
        rx = num(a.get('rx', a.get('ry', 0)))
        ry = num(a.get('ry', a.get('rx', 0)))
        if rx <= 0:
            return f"M{fmt(x)} {fmt(y)}h{fmt(w)}v{fmt(h)}h{fmt(-w)}Z"
        rx, ry = min(rx, w / 2), min(ry, h / 2)
        return (f"M{fmt(x + rx)} {fmt(y)}h{fmt(w - 2 * rx)}a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(rx)} {fmt(ry)}"
                f"v{fmt(h - 2 * ry)}a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(-rx)} {fmt(ry)}h{fmt(-(w - 2 * rx))}"
                f"a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(-rx)} {fmt(-ry)}v{fmt(-(h - 2 * ry))}"
                f"a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(rx)} {fmt(-ry)}Z")
    raise ValueError('unsupported element ' + tag)

def main():
    pairs = [p.split('=') for p in ICONS.split()]
    missing, out = [], []
    for name, file in pairs:
        svg = SRC / f'{file}.svg'
        if not svg.exists():
            missing.append(f'{name}={file}')
            continue
        root = ET.parse(svg).getroot()
        paths = [element_to_path(el) for el in root.iter() if el is not root and el.tag.split('}')[-1] in
                 ('path', 'line', 'polyline', 'polygon', 'circle', 'ellipse', 'rect')]
        out.append((name, file, paths))
    if missing:
        print('MISSING:', ' '.join(missing), file=sys.stderr)
    lines = [
        'package com.hashim.notepad.ui.icons',
        '',
        'import androidx.compose.ui.graphics.Color',
        'import androidx.compose.ui.graphics.SolidColor',
        'import androidx.compose.ui.graphics.StrokeCap',
        'import androidx.compose.ui.graphics.StrokeJoin',
        'import androidx.compose.ui.graphics.vector.ImageVector',
        'import androidx.compose.ui.graphics.vector.addPathNodes',
        'import androidx.compose.ui.unit.dp',
        '',
        '/*',
        ' * GENERATED by tools/gen_icons.py from Lucide (https://lucide.dev, ISC licence).',
        ' * One stroke family for the whole app: 24 px grid, round caps/joins, 1.75 px stroke.',
        ' * Do not hand-edit; add the icon to the generator list and regenerate.',
        ' */',
        'object AppIcons {',
        '    const val STROKE = 1.75f',
        '',
        '    private fun icon(name: String, vararg paths: String): ImageVector =',
        '        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)',
        '            .apply {',
        '                paths.forEach { d ->',
        '                    addPath(',
        '                        pathData = addPathNodes(d),',
        '                        fill = null,',
        '                        stroke = SolidColor(Color.Black),',
        '                        strokeLineWidth = STROKE,',
        '                        strokeLineCap = StrokeCap.Round,',
        '                        strokeLineJoin = StrokeJoin.Round,',
        '                    )',
        '                }',
        '            }',
        '            .build()',
        '',
    ]
    for name, file, paths in out:
        args = ', '.join('"' + p.replace('"', '') + '"' for p in paths)
        lines.append(f'    /** lucide: {file} */')
        lines.append(f'    val {name}: ImageVector by lazy {{ icon("{name}", {args}) }}')
    lines.append('}')
    OUT.write_text('\n'.join(lines) + '\n')
    print(f'wrote {len(out)} icons to {OUT}')

if __name__ == '__main__':
    main()
