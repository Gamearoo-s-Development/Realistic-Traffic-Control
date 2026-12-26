"""Block/item tables for convert_assets.py. Geometry and transforms mirror the 1.21.1 block models and BERs."""

NS = 'realistictrafficcontrol'


def tex(path):
    return NS + ':block/' + path


# ---------------------------------------------------------------------------------------------- categories

CATEGORIES = {
    'Traffic_Lights': ('Traffic Lights', 'RTC_Traffic_Light'),
    'Crossings': ('Railroad Crossings', 'RTC_Crossing_Gate_Lamps'),
    'Signs': ('Signs', 'RTC_Street_Sign'),
    'Roadwork': ('Roadwork & Barriers', 'RTC_Cone'),
    'Poles': ('Poles & Mounts', 'RTC_Pole'),
    'Tools': ('Tools', 'RTC_Screwdriver'),
}

# ---------------------------------------------------------------------------------------------- sounds

SOUNDS = {
    'SFX_RTC_Gate': ('gate', 'SFX_Attn_Moderate'),
    'SFX_RTC_Ped_Button': ('ped_button', 'SFX_Attn_Quiet'),
    'SFX_RTC_Safetran_Mechanical': ('safetran_mechanical', 'SFX_Attn_Loud'),
    'SFX_RTC_Safetran_Type_1': ('safetran_type_1', 'SFX_Attn_Loud'),
    'SFX_RTC_Safetran_Type_3': ('safetran_type_3', 'SFX_Attn_Loud'),
    'SFX_RTC_Screwdriver': ('screwdriver', 'SFX_Attn_VeryQuiet'),
    'SFX_RTC_Teardrop_Bell': ('teardrop_bell', 'SFX_Attn_Loud'),
    'SFX_RTC_Wayside_Horn': ('wayside_horn', 'SFX_Attn_Loud'),
    'SFX_RTC_Wch': ('wch', 'SFX_Attn_Loud'),
    'SFX_RTC_Wch_Mechanical_Bell': ('wch_mechanical_bell', 'SFX_Attn_Loud'),
    'SFX_RTC_Wigwag': ('wig_wag', 'SFX_Attn_Moderate'),
}

CONCRETE_COLORS = {
    'white': '#cfd5d6', 'orange': '#e06101', 'magenta': '#a9309f', 'light_blue': '#2489c7',
    'yellow': '#f1af15', 'lime': '#5ea918', 'pink': '#d5658f', 'gray': '#373a3e',
    'light_gray': '#7d7d73', 'cyan': '#157788', 'purple': '#64209c', 'blue': '#2c2e8f',
    'brown': '#603b1f', 'green': '#495b24', 'red': '#8e2121', 'black': '#080a0f',
}
DYE_ORDER = ['white', 'orange', 'magenta', 'light_blue', 'yellow', 'lime', 'pink', 'gray', 'light_gray', 'cyan',
             'purple', 'blue', 'brown', 'green', 'red', 'black']

# ---------------------------------------------------------------------------------------------- traffic lights

BULB_TEXTURES = {
    'Red': 'red_solid', 'Yellow': 'yellow_solid', 'Green': 'green',
    'RedArrowLeft': 'red_arrow_left', 'YellowArrowLeft': 'yellow_arrow_left', 'GreenArrowLeft': 'green_arrow_left',
    'RedArrowRight': 'red_arrow_right', 'YellowArrowRight': 'yellow_arrow_right',
    'GreenArrowRight': 'green_arrow_right', 'YellowArrowLeft2': 'yellow_arrow_left',
    'Cross': 'cross', 'DontCross': 'dontcross', 'StraightGreen': 'straight_green',
    'StraightYellow': 'straight_yellow', 'StraightRed': 'straight_red',
}

BULB_LIGHT = {'Red': '#a11', 'Yellow': '#a71', 'Green': '#1a5', 'Cross': '#999', 'DontCross': '#a51'}


def bulb_light(kind):
    for prefix, color in BULB_LIGHT.items():
        if kind.startswith(prefix):
            return color
    return '#777'


BULB_Z = -5.6 + 2


def bulb_element(i, x, y):
    return {
        'name': 'Bulb_%d' % i,
        'from': [x, y, BULB_Z], 'to': [x + 5.6, y + 5.5, BULB_Z],
        'faces': {'south': {'uv': [0, 0, 16, 16], 'texture': '#bulb%d' % i}},
    }


def traffic_light_parts(base_model, extra_models, cover_model, bulbs):
    """Parts for every lit-mask state ("L<mask>") plus the "Covered" state."""

    def fn(state):
        mask = 0
        covered = state == 'Covered'
        if state and state.startswith('L'):
            mask = int(state[1:])
        tex_map = {}
        glow_elems, dark_elems = [], []
        for i, (x, y, kind) in enumerate(bulbs):
            lit = bool(mask & (1 << i))
            tex_map['bulb%d' % i] = tex(BULB_TEXTURES[kind]) if lit else tex('bulb_lens_off')
            (glow_elems if lit else dark_elems).append(bulb_element(i, x, y))
        parts = [{'model': base_model}] + [{'model': m} for m in extra_models]
        if covered and cover_model:
            parts.append({'model': cover_model})
        if dark_elems:
            parts.append({'elements': dark_elems, 'textures': tex_map})
        if glow_elems:
            parts.append({'elements': glow_elems, 'textures': tex_map, 'glow': True})
        return parts

    return fn


def traffic_light(mc, cover, bulbs, extra=(), name=None, max_height=3.0):
    states = {}
    for mask in range(1, 1 << len(bulbs)):
        first = next(i for i in range(len(bulbs)) if mask & (1 << i))
        states['L%d' % mask] = {'light': bulb_light(bulbs[first][2])}
    states['Covered'] = {}
    return {
        'mc': mc, 'cat': 'Traffic_Lights', 'bulbs': bulbs, 'states': states, 'name': name,
        'parts_fn': traffic_light_parts(mc, list(extra), cover, bulbs), 'use': True, 'hint': 'configure',
        'component': 'RTC_TrafficLight', 'max_height': max_height, 'icon_state': 'L%d' % ((1 << len(bulbs)) - 1),
        'fit_back': True,
    }


TRAFFIC_LIGHTS = [
    traffic_light('traffic_light', 'traffic_light_covered',
                  [(5.2, 9, 'Red'), (5.2, 2.5, 'Yellow'), (5.2, -4, 'Green')], extra=['traffic_light_backing'],
                  name='Traffic Light'),
    traffic_light('traffic_light_hoz', 'traffic_light_hoz_covered',
                  [(0, 5.2, 'Red'), (5.6, 5.2, 'Yellow'), (11.5, 5.2, 'Green')], name='Horizontal Traffic Light'),
    traffic_light('traffic_light_1', 'traffic_light1_covered', [(5.2, 5.5, 'Yellow')], name='Single Beacon'),
    traffic_light('traffic_light_2', 'traffic_light2_covered',
                  [(5.2, 9, 'DontCross'), (5.2, 2.5, 'Cross')], name='Pedestrian Signal'),
    traffic_light('traffic_light_2_hoz', 'traffic_light2_hoz_covered',
                  [(2, 5, 'DontCross'), (9, 5, 'Cross')], name='Horizontal Pedestrian Signal'),
    traffic_light('traffic_light_4', 'traffic_light4_covered',
                  [(5.2, 22, 'RedArrowLeft'), (5.2, 15.3, 'YellowArrowLeft'), (5.2, 9, 'YellowArrowLeft2'),
                   (5.2, 2.5, 'GreenArrowLeft')], name='Flashing Yellow Arrow Signal'),
    traffic_light('traffic_light_4_hoz', 'traffic_light4_hoz_covered',
                  [(-5.5, 5.3, 'RedArrowLeft'), (1, 5.3, 'YellowArrowLeft'), (7, 5.3, 'YellowArrowLeft2'),
                   (14, 5.3, 'GreenArrowLeft')], name='Horizontal Flashing Yellow Arrow Signal'),
    traffic_light('traffic_light_5', 'traffic_light5_covered',
                  [(5.2, 22.5, 'Red'), (5.2, 15.5, 'Yellow'), (5.2, 9.5, 'Green'), (5.2, 3.5, 'YellowArrowLeft'),
                   (5.2, -3.5, 'GreenArrowLeft')], name='5-Section Traffic Light'),
    traffic_light('traffic_light_5_hoz', 'traffic_light5_hoz_covered',
                  [(-8, 5.3, 'Red'), (-1, 5.3, 'Yellow'), (5.2, 5.3, 'Green'),
                   (11, 5.3, 'YellowArrowLeft'), (18, 5.3, 'GreenArrowLeft')], name='Horizontal 5-Section Traffic Light'),
    traffic_light('traffic_light_doghouse', 'traffic_lightdoghouse_covered',
                  [(5.2, 10.5, 'Red'), (1, 2.5, 'YellowArrowLeft'), (1, -4, 'GreenArrowLeft'), (10.5, 2.5, 'Yellow'),
                   (10.5, -4, 'Green')], name='Doghouse Traffic Light'),
    traffic_light('traffic_light_6', 'traffic_light6_covered',
                  [(1.1, 10.5, 'Red'), (9.3, 10.5, 'Red'), (5, 3.5, 'Yellow'), (5, -3.5, 'Green')],
                  name='T Traffic Light'),
    traffic_light('traffic_light_7', 'traffic_light7_covered',
                  [(1.1, 10.5, 'Red'), (9.3, 10.5, 'Red'), (5, 3.5, 'Yellow')], name='HAWK Beacon'),
    traffic_light('traffic_light_8', 'traffic_light8_covered',
                  [(5, 13.5, 'Red'), (5, 6.5, 'Yellow'), (0.5, -0.5, 'GreenArrowLeft'), (9.3, -0.5, 'GreenArrowRight')],
                  name='Upside-down T Traffic Light'),
]

# ---------------------------------------------------------------------------------------------- crossing lamps

LAMP_TRANSFORMS = {
    'crossing_gate_lamps': {'ne': (0.28125, 0.9375, -0.5), 'nw': (-0.28125, 0.9375, -0.5),
                            'se': (0.25625, 0.9375, 0.4), 'sw': (-0.25625, 0.9375, 0.4)},
    'overhead_lamps': {'ne': (0.28125, 0.6875, -0.0625), 'nw': (-0.28125, 0.6875, -0.0625),
                       'se': (0.28125, 0.6875, 0.0625), 'sw': (-0.28125, 0.6875, 0.0625)},
    'ped_crossing_lamps': {'ne': (0, 0, 0), 'nw': (0, 0, 0), 'se': (0, 0, 0), 'sw': (0, 0, 0)},
}
LAMP_HOUSING = {'crossing_gate_lamps': 'crossing_gate_lamps_empty', 'ped_crossing_lamps': 'ped_crossing_light',
                'overhead_lamps': 'overhead_lamps'}


def lamp_parts(prefix, base_rot):
    def fn(state):
        parts = []
        housing = LAMP_HOUSING[prefix]
        if prefix == 'ped_crossing_lamps' and state in ('Flash1', 'Flash2'):
            housing = 'ped_crossing_light_' + state.lower()
        parts.append({'model': housing, 'ops': [('ry_center', base_rot)]})
        for q in ('ne', 'nw', 'se', 'sw'):
            if prefix != 'ped_crossing_lamps':
                parts.append({'model': '%s_%s_support' % (prefix, q), 'ops': [('ry_center', base_rot)]})
            lit = (state == 'Flash1' and q in ('ne', 'se')) or (state == 'Flash2' and q in ('nw', 'sw'))
            tx, ty, tz = LAMP_TRANSFORMS[prefix][q]
            parts.append({'model': '%s_%s_lamp%s' % (prefix, q, '_lit' if lit else ''),
                          'ops': [('ry_center', base_rot), ('t', tx, ty, tz)], 'glow': lit})
        return parts

    return fn


def lamps(mc, base_rot, name=None):
    return {'mc': mc, 'cat': 'Crossings', 'parts_fn': lamp_parts(mc, base_rot), 'name': name,
            'states': {'Flash1': {'light': '#a11'}, 'Flash2': {'light': '#a11'}},
            'component': 'RTC_CrossingDevice', 'component_data': {'Kind': 'Lamps'}}


# ---------------------------------------------------------------------------------------------- crossing gate

GATE_LENGTH = 4
GATE_LIGHT_OFFSET = 1
GATE_ANGLES = [-60 + 5 * i for i in range(13)]
GATE_FLASH = ['Off', 'Flash1', 'Flash2']


def tesr_box(name, x, y, z, w, h, d, texture, south, up, north, down, east, west):
    """TesrBoxHelper.Box(x, y, z, w, h, d, TextureInfoCollection(south, up, north, down, east, west))."""
    lo = [min(x, x + w), min(y, y + h), min(z, z + d)]
    hi = [max(x, x + w), max(y, y + h), max(z, z + d)]
    t = '#' + texture
    # The helper draws its "north" info at plane z and its "south" info at plane z + d.
    at_z, at_zd = ('south', 'north') if d < 0 else ('north', 'south')
    return {'name': name, 'from': lo, 'to': hi, 'faces': {
        at_z: {'uv': list(north), 'texture': t}, at_zd: {'uv': list(south), 'texture': t},
        'up': {'uv': list(up), 'texture': t}, 'down': {'uv': list(down), 'texture': t},
        'east': {'uv': list(east), 'texture': t}, 'west': {'uv': list(west), 'texture': t}}}


def gate_arm_elements():
    g = 'generic'
    c1 = ((0, 0, 1, 1), (0, 0, 8, 1), (0, 0, 1, 1), (0, 0, 8, 1), (0, 0, 8, 1), (0, 0, 8, 1))
    c2 = ((3, 4, 8, 5), (7, 4, 8, 5), (3, 3, 8, 4), (4, 4, 5, 5), (4, 4, 5, 9), (4, 4, 5, 9))
    c3 = ((5, 9, 12, 12), (1, 7, 8, 8), (6, 10, 13, 13), (2, 7, 9, 8), (5, 6, 6, 9), (2, 3, 3, 6))
    els = [tesr_box('Weight', -7.5, -9.5, 4, 1, 2, -8, g, *c1),
           tesr_box('WeightA', -6.5, -9.5, 4, 7, 2, -1, g, *c2),
           tesr_box('WeightB', -6.5, -9.5, -3, 7, 2, -1, g, *c2)]
    for i, (bx, by, bz, bw, bh) in enumerate([(-2.5, -7.5, 4, 3, 8.5), (-2.5, -7.5, -3, 3, 8.5), (0.5, -2, 4, 3, 3),
                                              (0.5, -2, -3, 3, 3), (3.5, -3.5, 4, 10, 6), (3.5, -3.5, -3, 10, 6)]):
        els.append(tesr_box('Brace%d' % i, bx, by, bz, bw, bh, -1, g, *c3))
    arm = ((0, 0, 16, 0.7), (0, 2, 16, 2.7), (0, 0, 15, 0.7), (0, 1, 16, 1.7), (0, 2, 3, 4), (0, 2, 3, 4))
    els.append(tesr_box('Arm', -(GATE_LENGTH * 16) - 13, -9.5, 0.5, GATE_LENGTH * 16 + 5.5, 2, -1, 'gate', *arm))
    return els


def gate_parts(state):
    angle_idx, flash = 0, 'Off'
    if state:
        a, f = state.split('_')
        angle_idx, flash = int(a[1:]), {'O': 'Off', 'F1': 'Flash1', 'F2': 'Flash2'}[f]
    angle = GATE_ANGLES[angle_idx]
    arm_ops = [('t', 0.5, 0.5, 0.5), ('s', 1 / 16, 1 / 16, 1 / 16), ('t', 3, 2, 0), ('r', 'z', angle)]
    parts = [{'model': 'crossing_gate_gate'},
             {'elements': gate_arm_elements(), 'textures': {'generic': tex('generic'), 'gate': tex('gate')},
              'ops': arm_ops, 'px': False}]
    light_x = -20.5 - GATE_LIGHT_OFFSET * 16
    step = -(GATE_LENGTH - GATE_LIGHT_OFFSET) * 16 / 2 + 1
    for n, lit in enumerate([flash == 'Flash2', flash == 'Flash1', flash != 'Off']):
        x = light_x + step * n
        parts.append({'model': 'crossing_gate_light_on' if lit else 'crossing_gate_light', 'glow': lit,
                      'ops': arm_ops + [('t', x, -7.5, -8), ('s', 16, 16, 16)]})
    return parts


def gate_states():
    states = {}
    for i in range(len(GATE_ANGLES)):
        for f in ('O', 'F1', 'F2'):
            if i == 0 and f == 'O':
                continue
            states['A%d_%s' % (i, f)] = {'light': '#a11' if f != 'O' else None}
    return states


# ---------------------------------------------------------------------------------------------- wig-wags

WIGWAG_ANGLES = [-28 + 4 * i for i in range(15)]


def wigwag_parts(vertical):
    def fn(state):
        angle, lamp_on = 0, False
        if state:
            angle, lamp_on = WIGWAG_ANGLES[int(state[1:])], True
        pivot = 0.45 / 16
        if vertical:
            ops = [('t', 0.5, 0.4375, 0.27)]
            prefix = 'vertical_wig_wag'
        else:
            ops = [('t', 0.5, 0.545, 0.5), ('t', -0.5, -0.5, -0.5), ('t', 0.03, 0.06, 0.21 + 1 / 16),
                   ('t', -3.5 / 16, 16.5 / 16, 7.5 / 16), ('r', 'z', 180)]
            prefix = 'wig_wag'
        ops += [('t', 0, pivot, 0), ('r', 'z', angle), ('t', 0, -pivot, 0)]
        return [{'model': prefix},
                {'model': prefix + '_arm_mount', 'ops': ops},
                {'model': prefix + '_arm_lamp_' + ('on' if lamp_on else 'off'), 'ops': ops, 'glow': lamp_on}]

    return fn


def wigwag(mc, vertical, name=None):
    return {'mc': mc, 'cat': 'Crossings', 'parts_fn': wigwag_parts(vertical), 'name': name,
            'states': {'S%d' % i: {'light': '#a11'} for i in range(len(WIGWAG_ANGLES))},
            'component': 'RTC_CrossingDevice', 'component_data': {'Kind': 'WigWag'}}


# ---------------------------------------------------------------------------------------------- relay

RELAY_SEGMENTS = [('crossing_relay_se', 0, 0, 0), ('crossing_relay_sw', -1, 0, 0), ('crossing_relay_nw', -1, 0, -1),
                  ('crossing_relay_ne', 0, 0, -1), ('crossing_relay_top_ne', 0, 1, -1),
                  ('crossing_relay_top_se', 0, 1, 0), ('crossing_relay_top_sw', -1, 1, 0),
                  ('crossing_relay_top_nw', -1, 1, -1)]


def relay_parts(state):
    return [{'model': m, 'ops': [('t', x, y, z)]} for m, x, y, z in RELAY_SEGMENTS]


# ---------------------------------------------------------------------------------------------- street lights

def _side_end(side, height, end):
    return ((0, 0, side, height), (0, 0, end, end), (0, 0, side, height), (0, 0, end, end), (0, 0, side, height),
            (0, 0, side, height))


_ARM = ((0, 0, 2, 2), (0, 0, 16, 2), (0, 0, 2, 2), (0, 0, 16, 2), (0, 0, 16, 2), (0, 0, 16, 2))
_LAMP = _side_end(2, 13, 1)


def _lamp_head(arm_z, rail_z, end_b_z):
    return [tesr_box('Arm', 7, 65.35, arm_z, 2, 2, 16, 'generic', *_ARM),
            tesr_box('Rail_L', 5, 64.35, rail_z, 1, 1, 14, 'generic', *_ARM),
            tesr_box('Rail_R', 10, 64.35, rail_z, 1, 1, 14, 'generic', *_ARM),
            tesr_box('End_A', 6, 64.35, rail_z, 4, 1, 1, 'generic', *_ARM),
            tesr_box('End_B', 6, 64.35, end_b_z, 4, 1, 1, 'generic', *_ARM),
            tesr_box('Cap', 6, 65.34, rail_z, 4, 0, 14, 'generic', *_ARM)]


def street_light_parts(double):
    def fn(state):
        textures = {'generic': tex('generic'), 'yellow': tex('yellow')}
        body = [tesr_box('Post_0', 6, 0, 6, 4, 16, 4, 'generic', *_side_end(4, 16, 4)),
                tesr_box('Post_1', 6, 16, 6, 4, 16, 4, 'generic', *_side_end(4, 16, 4)),
                tesr_box('Post_2', 7, 32, 7, 2, 16, 2, 'generic', *_side_end(2, 16, 2)),
                tesr_box('Post_3', 7, 48, 7, 2, 16, 2, 'generic', *_side_end(2, 16, 2))]
        body += _lamp_head(23.2, 25.2, 38.2)
        lamps_ = [tesr_box('Lamp_A', 7, 64.83, 26.2, 2, 0.5, 12, 'yellow', *_LAMP)]
        if double:
            body += _lamp_head(-23.2, -23.2, -10.2)
            lamps_.append(tesr_box('Lamp_B', 7, 64.83, -22.2, 2, 0.5, 12, 'yellow', *_LAMP))
        brace = [tesr_box('Brace', 0, 0, 0, 2, 2, 16, 'generic', *_ARM)]
        parts = [{'elements': body, 'textures': textures},
                 {'elements': lamps_, 'textures': textures, 'glow': state == 'On'},
                 {'elements': brace, 'textures': textures, 'ops': [('t', 0.4375, 3.75, 0.5625), ('r', 'x', -20)]}]
        if double:
            parts.append({'elements': brace, 'textures': textures,
                          'ops': [('t', 0.4375, 3.75, 0.5625), ('t', 0, 0.34375, -1.0625), ('r', 'x', 20)]})
        return parts

    return fn


# ---------------------------------------------------------------------------------------------- signs

SIGN_DIR = 'signs/df35999e-5ec7-4829-af99-e3bfd6c51c42/'


def sign_parts(front, back):
    def fn(state):
        return [{'elements': [{'name': 'Face', 'from': [0, 0, 8], 'to': [16, 16, 8], 'faces': {
            'south': {'uv': [0, 0, 16, 16], 'texture': '#front'},
            'north': {'uv': [0, 0, 16, 16], 'texture': '#back'}}}],
            'textures': {'front': tex(SIGN_DIR + front), 'back': tex(SIGN_DIR + back)}}]

    return fn


# ---------------------------------------------------------------------------------------------- blocks

def simple(mc, cat, **kw):
    d = {'mc': mc, 'cat': cat}
    d.update(kw)
    return d


def bell(mc, sound, name=None):
    return simple(mc, 'Crossings', name=name, component='RTC_CrossingDevice',
                  component_data={'Kind': 'Bell', 'Sound': sound})


BLOCKS = TRAFFIC_LIGHTS + [
    simple('traffic_light_control_box', 'Traffic_Lights', use=True, hint='configure',
           component='RTC_ControlBox'),
    simple('pedestrian_button', 'Traffic_Lights', use=True, hint='press', component='RTC_PedestrianButton'),
    simple('traffic_sensor_left', 'Traffic_Lights', component='RTC_TrafficSensor', component_data={'Kind': 'Left'}),
    simple('traffic_sensor_straight', 'Traffic_Lights', component='RTC_TrafficSensor',
           component_data={'Kind': 'Straight'}),
    simple('traffic_sensor_right', 'Traffic_Lights', component='RTC_TrafficSensor', component_data={'Kind': 'Right'}),

    {'mc': 'crossing_relay_box', 'id': 'RTC_Crossing_Relay', 'cat': 'Crossings', 'parts_fn': relay_parts,
     'name': 'Crossing Relay', 'use': True, 'hint': 'configure', 'component': 'RTC_CrossingRelay',
     'hitbox': [[0, 0, 0, 2, 2, 2]]},
    {'mc': 'crossing_gate_gate', 'cat': 'Crossings', 'parts_fn': gate_parts, 'states': gate_states(),
     'name': 'Crossing Gate', 'component': 'RTC_CrossingDevice', 'component_data': {'Kind': 'Gate'}},
    lamps('crossing_gate_lamps', 180, name='Crossing Lamps'),
    lamps('ped_crossing_lamps', 180, name='Pedestrian Crossing Lamps'),
    lamps('overhead_lamps', 0, name='Cantilever Crossing Lamps'),
    wigwag('wig_wag', False, name='Wig-Wag'),
    wigwag('vertical_wig_wag', True, name='Vertical Wig-Wag'),
    bell('wch_bell', 'SFX_RTC_Wch'),
    bell('wayside_horn', 'SFX_RTC_Wayside_Horn'),
    bell('wch_mechanical_bell', 'SFX_RTC_Wch_Mechanical_Bell'),
    bell('teardrop_bell', 'SFX_RTC_Teardrop_Bell'),
    bell('safetran_type_1', 'SFX_RTC_Safetran_Type_1'),
    bell('safetran_type_3', 'SFX_RTC_Safetran_Type_3'),
    bell('safetran_mechanical', 'SFX_RTC_Safetran_Mechanical'),
    simple('crossing_gate_base', 'Crossings'),
    simple('crossing_gate_pole', 'Crossings', rotation='None'),
    simple('crossing_gate_crossbuck', 'Crossings'),
    simple('overhead', 'Crossings'),
    simple('overhead_pole', 'Crossings'),
    simple('overhead_crossbuck', 'Crossings'),
    simple('quiet_zone_signal', 'Crossings'),
    simple('gate_guard', 'Crossings', sound='Stone'),
    simple('shunt_island', 'Crossings', component='RTC_Shunt', component_data={'Kind': 'Island'}),
    simple('shunt_border', 'Crossings', component='RTC_Shunt', component_data={'Kind': 'Border'}),
    simple('rtc_400', 'Crossings', props={'facing': 'south'}),
    simple('warn_signal', 'Crossings', props={'facing': 'south'}),
    simple('redstone_sensor', 'Crossings', name='Train Sensor'),

    simple('sign', 'Signs', parts_fn=sign_parts('misc/misc1', 'misc/misc1b'), name='Stop Sign', max_height=1.0,
           component='RTC_Sign'),
    simple('digital_sign', 'Signs'),
    simple('digital_sign_controller', 'Signs'),
    simple('message_board', 'Signs'),
    simple('street_sign', 'Signs'),

    simple('cone', 'Roadwork', rotation='NESW', sound='Stone'),
    simple('channelizer', 'Roadwork', sound='Stone'),
    simple('drum', 'Roadwork', sound='Stone'),
    simple('type_3_barrier', 'Roadwork',
           props={'facing': 'north', 'isfurthestleft': 'true', 'isfurthestright': 'true'}),
    simple('type_3_barrier_right', 'Roadwork',
           props={'facing': 'north', 'isfurthestleft': 'true', 'isfurthestright': 'true'}),
    simple('traffic_rail', 'Roadwork', props={'facing': 'north', 'isfurthestleft': 'true', 'isfurthestright': 'true'}),
    simple('generator', 'Roadwork'),
    simple('street_light_single', 'Roadwork', sound='Stone', component='RTC_StreetLight',
           parts_fn=street_light_parts(False), states={'On': {'light': '#fd9'}}, max_height=4.5),
    simple('street_light_double', 'Roadwork', sound='Stone', component='RTC_StreetLight',
           parts_fn=street_light_parts(True), states={'On': {'light': '#fd9'}}, max_height=4.5),
] + [
    simple('concrete_barrier', 'Roadwork', sound='Stone', props={'facing': 'north', 'dye': str(i)},
           id='RTC_Concrete_Barrier' + ('' if i == 0 else '_' + ''.join(p.capitalize() for p in c.split('_'))),
           name='Concrete Barrier' + ('' if i == 0 else ' (%s)' % c.replace('_', ' ').title()))
    for i, c in enumerate(DYE_ORDER)
] + [
    simple(p, 'Poles', rotation='None') for p in
    ('pole', 'wood_pole', 'plus_pole', 't_pole', 'd_pole', 'dh_pole', 'c_pole', 'ch_pole', 'h_pole', 'u_t_pole', 'tag')
] + [
    simple('horizontal_pole', 'Poles'),
    simple('pole_base', 'Poles'),
    simple('stand', 'Poles'),
    simple('wire_anchor', 'Poles', props={'wood': 'false'}),
]

ITEMS = [
    {'mc': 'screwdriver', 'use': True,
     'description': 'Use on a control box to select it, then on traffic lights to link them.'},
    {'mc': 'wire_cutter', 'use': True, 'description': 'Use on a linked device to unlink it.'},
    {'mc': 'cover_hook', 'use': True, 'description': 'Use on a traffic light to bag or unbag it.'},
    {'mc': 'crossing_relay_tuner', 'use': True,
     'description': 'Use on a crossing relay to select it, then on lamps, gates, bells and shunts to link them.'},
]

LANG_EXTRA = {
    'interactionHints.configure': 'Configure',
    'interactionHints.press': 'Press',
}
