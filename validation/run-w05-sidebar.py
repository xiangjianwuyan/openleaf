"""Use a real swipe and click to verify the isolated QA app's wide sidebar."""
import argparse
import re
import subprocess
import xml.etree.ElementTree as ET

QA = 'org.openleaf.reader.localreaderqa'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adb', default='adb')
    parser.add_argument('--serial', required=True)
    args = parser.parse_args()

    def adb(*command):
        return subprocess.check_output([args.adb, '-s', args.serial, *command], timeout=30).decode('utf-8', 'replace')

    def require(ok, reason):
        if not ok:
            raise SystemExit(reason)

    def screen():
        raw = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
        begin, end = raw.find('<hierarchy'), raw.find('</hierarchy>')
        require(begin >= 0 and end > begin, f'No hierarchy: {raw}')
        tree = ET.fromstring(raw[begin:end + len('</hierarchy>')])
        require(tree.get('rotation') in ('1', '3'), 'Expected landscape rotation')
        top = tree.find('node')
        require(top is not None and top.get('package') == QA, 'Not isolated QA foreground')
        return top

    def bounds(node):
        values = tuple(map(int, re.findall(r'-?\d+', node.get('bounds', ''))))
        require(len(values) == 4 and values[0] < values[2] and values[1] < values[3], f'Invalid visible bounds: {values}')
        return values

    def routes(root):
        return {n.get('content-desc'): n for n in root.iter('node')
                if n.get('clickable') == 'true' and n.get('package') == QA
                and n.get('content-desc', '').startswith('切换到')}

    def sidebar(root):
        matches = [node for node in root.iter('node')
                   if node.get('class') == 'android.widget.ScrollView' and routes(node)]
        require(len(matches) == 1, 'No unique scrollable sidebar containing the navigation entries')
        return matches[0]

    def tap(node):
        left, top, right, bottom = bounds(node)
        adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))

    def swipe(side, up):
        left, top, right, bottom = bounds(side)
        x = str((left + right) // 2)
        y1 = str(top + (bottom - top) * 85 // 100)
        y2 = str(top + (bottom - top) * 52 // 100)
        if not up:
            y1, y2 = y2, y1
        adb('shell', 'input', 'swipe', x, y1, x, y2, '550')

    require(adb('get-state').strip() == 'device', 'Device is not ready')
    adb('shell', 'am', 'force-stop', QA)
    require('Status: ok' in adb('shell', 'am', 'start', '-W', '-n', QA + '/org.openleaf.reader.MainActivity'), 'QA launch failed')
    first = screen()
    first_routes = routes(first)
    require(first_routes.get('切换到书库') is not None, 'Shelf navigation is missing')
    _, shelf_top, _, shelf_bottom = bounds(first_routes['切换到书库'])
    full_height = shelf_bottom - shelf_top
    require('切换到我的' not in first_routes, 'This fixture needs a short landscape viewport with the fifth entry initially hidden')
    print('before:', {name: bounds(node) for name, node in first_routes.items()}, flush=True)
    swipe(sidebar(first), True)
    moved = screen()
    moved_routes = routes(moved)
    mine = moved_routes.get('切换到我的')
    require(mine is not None, 'Real gesture did not reveal the fifth entry')
    require(bounds(mine)[3] - bounds(mine)[1] >= full_height, 'Fifth entry is still clipped')
    print('after:', {name: bounds(node) for name, node in moved_routes.items()}, flush=True)
    tap(mine)
    selected = screen()
    require(any(n.get('text') == '阅读、文件与自己的偏好。' for n in selected.iter('node')), 'Mine page did not open')
    shelf = routes(selected).get('切换到书库')
    if shelf is None or bounds(shelf)[3] - bounds(shelf)[1] < full_height:
        swipe(sidebar(selected), False)
        shelf = routes(screen()).get('切换到书库')
    require(shelf is not None, 'Could not return to the shelf entry')
    tap(shelf)
    require(any(n.get('content-desc') == '导入本机书籍' for n in screen().iter('node')), 'Shelf did not reopen')
    print('PASS: physical landscape device swipe revealed the fifth entry; taps opened Mine and returned to Shelf')


if __name__ == '__main__':
    main()
