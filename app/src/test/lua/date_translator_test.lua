-- Test the bundled timestamp shortcut without relying on the system clock.
local assets = "app/src/main/assets/shared/"
local function read(path)
    local file = assert(io.open(assets .. path, "r"))
    local content = file:read("*a")
    file:close()
    return content
end

local schema = read("rime_frost.schema.yaml")
local trigger = assert(schema:match("\n%s+timestamp:%s+(%S+)"))
assert(trigger == "/ts")
assert(schema:find("lua_translator@*date_translator", 1, true))
assert(schema:find('punct: "^/([0-9]|10|[A-Za-z]+)$"', 1, true))
assert(read("symbols_v.yaml"):find("'/ts': [ʦ, ʧ]", 1, true))

local out = {}
Candidate = function(_, first, last, value)
    return {start = first, stop = last, value = value}
end
yield = function(c) out[#out + 1] = c end
os.time = function() return 1796763210 end

local translator = assert(loadfile(assets .. "lua/date_translator.lua"))()
for _, use_config in ipairs({true, false}) do
    local config = {
        get_string = function(_, key)
            if use_config and key == "date_translator/timestamp" then return trigger end
            if use_config then return schema:match("\n  " .. key:match("/([^/]+)$") .. ":%s+(%S+)") end
        end,
    }
    local env = {name_space = "*date_translator", engine = {schema = {config = config}}}
    translator.init(env)
    for _, input in ipairs({"rq", "sj", "xq", "dt", "ts", "/", "/t", "/tsx"}) do
        out = {}
        translator.func(input, {start = 0, _end = #input}, env)
        assert(#out == 0, "unexpected shortcut for " .. input)
    end
    out = {}
    translator.func("/ts", {start = 0, _end = 3}, env)
    assert(#out == 1 and out[1].value == "1796763210" and out[1].stop == 3)
    for _, input in ipairs({"/rq", "/sj", "/xq", "/dt"}) do
        out = {}
        translator.func(input, {start = 0, _end = #input}, env)
        assert(#out > 0, "lost shortcut " .. input)
    end
end
print("Timestamp shortcut checks passed")
