local filter = dofile('app/src/main/assets/shared/lua/chen_custom_phrase_pos.lua')
local tests = 0
local function candidate(text, n, options)
    options = options or {}
    local c = {text = text, type = options.type or (n and 'user_table' or 'normal'),
        start = options.start or 0, _end = options.finish or 3}
    function c:get_genuine() return self end
    function c:to_phrase()
        return {lang_name = options.dictionary or 'custom_phrase',
            entry = {commit_count = n, custom_code = options.code or 'zmy '}}
    end
    return c
end
local function check(candidates, expected, raw, start, managed)
    local consumed, output = 0, {}
    local env = {engine = {schema = {config = {get_string = function() return 'custom_phrase' end}},
        context = {input = raw or 'zmy', composition = {back = function()
            return {start = start or 0, _end = #(raw or 'zmy')}
        end}}}}
    filter.init(env)
    if managed then env.managed = managed end
    local stream = {iter = function(self)
        return function(state)
            assert(state == self, 'iterator state must be passed')
            consumed = consumed + 1
            return candidates[consumed]
        end, self
    end}
    yield = function(c)
        output[#output + 1] = c.text
        -- Without custom phrases, each candidate must be emitted immediately.
        if expected == 'stream' then assert(consumed == #output) end
    end
    filter.func(stream, env)
    filter.fini(env)
    assert(env.dictionary == nil)
    if expected ~= 'stream' then assert(table.concat(output, ',') == expected, table.concat(output, ',')) end
    tests = tests + 1
end
local a, b, c = candidate('怎么样'), candidate('在没有'), candidate('normal3')
check({candidate('邹明妤', 2), a, b}, '怎么样,邹明妤,在没有')
check({candidate('x', 0), a}, 'x,怎么样')
check({candidate('x', -5), a}, 'x,怎么样')
check({candidate('x', 2147483647), a}, '怎么样,x')
check({candidate('x', 100), a, b}, '怎么样,在没有,x')
check({candidate('x', 2), candidate('y', 2), a, b, c}, '怎么样,x,y,在没有,normal3')
check({candidate('x', 4), candidate('y', 1), a, b, c}, 'y,怎么样,在没有,x,normal3')
check({candidate('x', 3), candidate('y', 3)}, 'x,y')
check({a, b, c}, 'stream')
check({}, '')
check({candidate('pinned', nil, {type = 'chen_pinned'}), candidate('x', 1), a}, 'pinned,x,怎么样')
for _, options in ipairs({{dictionary = 'cn_en'}, {type = 'user_phrase'}, {code = 'zm '}, {start = 1}, {finish = 2}}) do
    check({candidate('excluded', 2, options), a}, 'excluded,怎么样')
end
check({candidate('excluded', 2), a}, 'excluded,怎么样', 'zmyx')
check({candidate('excluded', 2), a}, 'excluded,怎么样', 'zm')
check({candidate('x', 2, {start = 3, finish = 6}), a, b}, '怎么样,x,在没有', '你zmy', 3)
local many = {}
for i = 1, 10000 do many[i] = candidate(tostring(i)) end
check(many, 'stream')
-- The imported position 1, the default position 3 and an old duplicate are
-- recognized from the persisted marker without re-enabling enhancement.
local file = assert(io.tmpfile())
file:write([[
my	zmy	4
same	zmy	2
# >>> chen dictionary enhancement
imported	zmy	1
preset	zmy	3
same	zmy	1
# <<< chen dictionary enhancement
]])
file:seek("set")
local managed = filter.index_managed(file)
file:close()
assert(managed['zmy\0same'].enhanced == false and managed['zmy\0same'].n == 2)
assert(managed['zmy\0imported'].enhanced and managed['zmy\0preset'].enhanced)
local plain = candidate('first')
check({candidate('my', 4), candidate('imported', 1), candidate('preset', 3), plain, b, c},
    'first,在没有,normal3,my,imported,preset', nil, nil, managed)
check({candidate('imported', 1), candidate('preset', 3), plain, b, c},
    'first,在没有,normal3,imported,preset', nil, nil, managed)
check({candidate('imported', 1), plain}, 'first,imported', nil, nil, managed)
check({candidate('imported', 1)}, 'imported', nil, nil, managed)
check({candidate('imported', 1), plain, b, c, candidate('normal4'), candidate('normal5'), candidate('normal6')},
    'first,在没有,normal3,normal4,normal5,normal6,imported', nil, nil, managed)
check({plain, candidate('imported', 1), b, candidate('my', 4), c},
    'first,在没有,my,normal3,imported', nil, nil, managed)

check({candidate('same', 1), candidate('imported', 1), plain, b},
    'first,same,在没有,imported', nil, nil, managed)
check({candidate('pinned', nil, {type = 'chen_pinned'}), candidate('my', 4), candidate('imported', 1), plain},
    'pinned,first,my,imported', nil, nil, managed)
check({candidate('imported', 1, {dictionary = 'cn_en'}), plain},
    'imported,first', nil, nil, managed)
-- Match the real medicine asset and the native stabledb completion shape:
-- typing sai returns the full stored code and a completion, not a user_table.
local medicine = assert(io.open('app/src/main/assets/shared/chen_dicts/medicine.txt', 'r'))
local stored_code
for line in medicine:lines() do
    stored_code = line:match('^腮腺炎疫苗\t([^\r]+)')
    if stored_code then break end
end
medicine:close()
assert(stored_code == 'sai xian yan yi miao')
local managed_medicine = {[stored_code .. '\0腮腺炎疫苗'] = {n = 3, enhanced = true}}
local incomplete = candidate('腮腺炎疫苗', 3, {code = stored_code .. ' ', type = 'completion'})
incomplete.comment = '~ xian yan yi miao'
local sai_normal = {candidate('塞'), candidate('赛')}
check({incomplete, sai_normal[1], sai_normal[2]}, '塞,赛,腮腺炎疫苗', 'sai', nil, managed_medicine)
check({sai_normal[1], incomplete, sai_normal[2]}, '塞,赛,腮腺炎疫苗', 'sai', nil, managed_medicine)
check({candidate('腮腺炎疫苗', nil, {code = stored_code .. ' ', type = 'user_phrase'}), sai_normal[1]},
    '腮腺炎疫苗,塞', 'sai', nil, managed_medicine)
check({candidate('腮腺炎疫苗', nil, {code = stored_code .. ' ', type = 'completion', dictionary = 'rime_frost'}), sai_normal[1]},
    '腮腺炎疫苗,塞', 'sai', nil, managed_medicine)
local pin_shadow = {type = 'chen_pinned', text = incomplete.text, start = incomplete.start, _end = incomplete._end}
function pin_shadow:get_genuine() return incomplete end
check({pin_shadow, sai_normal[1], sai_normal[2]}, '塞,赛,腮腺炎疫苗', 'sai', nil, managed_medicine)

-- Exercise the actual pin filter and its ShadowCandidate marker.
local pin = dofile('app/src/main/assets/shared/lua/pin_cand_filter.lua')
ShadowCandidate = function(c, kind, text, comment)
    return setmetatable({type = kind, text = text, comment = comment}, {__index = c})
end
local candidates = {candidate('custom', 2), candidate('pin'), a}
for _, item in ipairs(candidates) do item.preedit = 'zmy' end
local index, pinned = 0, {}
yield = function(c) pinned[#pinned + 1] = c end
pin.func({iter = function(self)
    return function(state)
        assert(state == self)
        index = index + 1
        return candidates[index]
    end, self
end}, {pin_cands = {zmy = {'pin'}}, engine = {context = {
    get_option = function() return true end,
    get_preedit = function() return {text = 'zmy'} end,
}}})
assert(pinned[1].type == 'chen_pinned')
check(pinned, 'pin,custom,怎么样')
print(('PASS: %d filter tests'):format(tests))
