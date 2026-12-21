-- Exercise the bundled translators, including stale broad recognizer tags.
local root = 'app/src/main/assets/shared/'
local file = assert(io.open(root .. 'rime_frost.schema.yaml'))
local schema = file:read('*a')
file:close()
local config = {}
function config:get_string(key)
    if key == 'lunar' then return schema:match('\nlunar: (%S+)') end
    local tag = key:match('^recognizer/patterns/([%w_]+)$')
    if tag then return schema:match('\n    ' .. tag .. ': "([^"]+)"') end
end
local out
Candidate = function(_, _, _, text) return {text = text} end
yield = function(c) out[#out + 1] = c.text end
local function translator(name, tag)
    local mod = dofile(root .. 'lua/' .. name .. '.lua')
    local env = {name_space = '*' .. name, engine = {schema = {config = config}}}
    if type(mod) == 'table' then mod.init(env); mod = mod.func end
    return function(input)
        out = {}
        mod(input, {start = 0, _end = #input, has_tag = function(_, key) return tag == key end}, env)
        return out[1]
    end
end
local lunar = translator('lunar', 'gregorian_to_lunar')
assert(config:get_string('lunar') == '/nl')
assert(not lunar('nl') and not lunar('N2026122x'))
assert(lunar('/nl') and lunar('N20261221'):find('冬月十三'))
local calc = translator('calculator', 'calculator')
for _, input in ipairs({'vla', 'VLA', 'vlan', 'vpn', 'vsin', 'v2ray', 'v1+', 'v1/0'}) do
    assert(not calc(input), input)
end
assert(calc('v1+2') == '3' and calc('Vsqrt(9)') == '3' and calc('vpi'))
local number = translator('number_translator', 'number')
assert(number('R12.30') and not number('RMB12') and not number('R12x'))
assert(not translator('number_translator', 'abc')('R12'))
local unicode = translator('unicode', 'unicode')
assert(unicode('U62fc') == '拼' and not unicode('U62fcx'))
print('Shortcut collision checks passed')
