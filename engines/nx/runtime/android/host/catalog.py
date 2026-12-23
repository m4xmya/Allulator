"""Generate one immutable Android profile table. Only the selected row is used in a game process."""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'dm/games'))
import game  # noqa: E402

TABLES = ('DRS_CTL FPS_HALF_DRAW FPS_STEPS FPS_VMODE MESH_PREPASS_CUT MESH_VEGETATION_CUT '
          'FS_NAN_ZERO RENDER_CFG RENDER_QUALITY RES_LEVELS RT_POOL SHAPE_TABLE SUBGROUP_ONE_LANE WINDOW_FN WINDOW_ROW '
          'WINDOW_TABLE LOCAL_BCAT UE_SET').split()
STRINGS = ('MODULES', 'DISPLAY_VERSIONS')


def count(value):
    """Number of elements in the outer C initializer, ignoring quoted commas and nested braces."""
    depth = 0
    n = 1
    for tok in re.findall(r'"(?:[^"\\]|\\.)*"|[{},]', value):
        if tok == '{': depth += 1
        if tok == '}': depth -= 1
        if tok == ',' and depth == 1: n += 1
    return n


def generate(ids, out):
    rows = []
    seeds = []
    defaults = {'DLSS_INPUT_LOWER_DIV': '0', 'DLSS_INPUT_UPPER_DIV': '0'}
    fg = ROOT / 'dm/gfx/vk_android/vka_fgprof.c'
    defaults.update(re.findall(r'^#define DM_GAME_(FG_\w+) (\S+)', fg.read_text(), re.M))
    for title in ids:
        base = game.load(title)
        games = [(0, base)] + [(int(i), game.load(g)) for i, g in (base.pairs('programs') if base.get('programs', '') else [])]
        for program, g in games:
            d = defaults | dict(re.findall(r'^#define DM_GAME_(\w+) (.+)$', game.header_one(g), re.M))
            for k in ('LOCAL_BCAT', 'UE_SET'):
                d['N' + k] = str(count(d[k]) if k in d else 0)
                d.setdefault(k, '{{0}}')
            rows.append((title, program, d))
            seeds.append(game.seed_header(g))
    keys = sorted(set().union(*(d.keys() for _, _, d in rows)))
    header = ['#pragma once', '#include <stdint.h>', '#include <stddef.h>', '#define DM_GAME_CATALOG 1']
    fields = ['const char *title;', 'int program;', 'unsigned multi;', 'unsigned seed;']
    data = [[f'"{title}"', str(program), str(int(bool(game.load(title).get("programs", ""))))] for title, program, _ in rows]
    seed_data = ['#pragma once', '#include "game_profile.h"']
    unique = list(dict.fromkeys(seeds))
    for i, seed in enumerate(unique):
        seed_data.append(seed.replace('dm_vk_prewarm_', f'dm_seed_{i}_'))
    for i, seed in enumerate(seeds):
        data[i].append(str(unique.index(seed)))
    for k, typ in [('seed', 'unsigned char *'), ('compute', 'uint64_t *'), ('seed_len', 'size_t'), ('compute_count', 'size_t')]:
        vals = ', '.join(f'dm_seed_{i}_{k}' for i in range(len(unique)))
        seed_data += [f'static const {typ} dm_all_{k}[] = {{{vals}}};',
                      f'#define dm_vk_prewarm_{k} (dm_all_{k}[dm_selected->seed])']
    for k in keys:
        values = [d[k] for _, _, d in rows]
        field = 'p_' + k.lower()
        macro = '#define DM_GAME_' + k + ' '
        if k in TABLES:
            variants = list(dict.fromkeys(values))
            width = max(map(count, variants))
            header += [macro + '{' + ', '.join(variants) + '}', f'#define DM_WIDTH_{k} {width}',
                       f'#define DM_INDEX_{k} (dm_selected->{field})']
            fields.append(f'unsigned {field};')
            values = [str(variants.index(x)) for x in values]
        elif k in STRINGS:
            # DISPLAY_VERSIONS is a comma-separated sequence of {build, version} pairs.
            values = ['{' + ', '.join(re.findall(r'"(?:[^"\\]|\\.)*"', v)) + '}' for v in values]
            width = max(map(count, values))
            fields.append(f'const char *{field}[{width}];')
            refs = [f'dm_selected->{field}[{i}]' for i in range(width)]
            if k == 'DISPLAY_VERSIONS':
                refs = [', '.join(refs[i:i + 2]) for i in range(0, width, 2)]
            header.append(macro + '{' + '}, {'.join(refs) + '}' if k == 'DISPLAY_VERSIONS'
                          else macro + '{' + ', '.join(refs) + '}')
        elif len(set(values)) == 1 and k not in ('ID', 'NAME'):
            header.append(macro + values[0])
            continue
        else:
            if k in ('SHARED_FONT_TTF', 'NVN_API_MAJOR', 'NVN_API_MINOR') or any(v.startswith('{') for v in values):
                raise ValueError(f'{k} needs a catalog representation')
            typ = ('const char *' if values[0].startswith('"') else 'uint64_t' if any(v.endswith('ull') for v in values)
                   else 'double' if any('.' in v for v in values) else 'int')
            fields.append(f'{typ} {field};')
            header.append(macro + f'(dm_selected->{field})')
        for row, value in zip(data, values): row.append(value)
    header += ['typedef struct {', *fields, '} dm_profile_t;', 'extern const dm_profile_t *dm_selected;',
               'const char *dm_catalog_program(int index);']
    body = ['#include "game_profile.h"', 'static const dm_profile_t catalog[] = {']
    body.extend('    {' + ', '.join(row) + '},' for row in data)
    body.append('};')
    for name, lines in [('game_profile.h', header), ('catalog.inc', body), ('vk_prewarm_seed.h', seed_data)]:
        game.write_if_changed(out / name, '\n'.join(lines) + '\n')


if __name__ == '__main__':
    generate(sys.argv[1].split(','), Path(sys.argv[2]))
