-- Candidate positions from stabledb commits. Managed enhancement entries share
-- the table on disk, but must not spend the slots reserved for personal phrases.
local M = {}
local BEGIN = "# >>> chen dictionary enhancement"
local END = "# <<< chen dictionary enhancement"

local function phrase_key(code, text)
    return code:gsub("^ +", ""):gsub(" +$", "") .. "\0" .. text
end

local function phrase_line(line)
    if line:sub(1, 1) == "#" then return nil end
    local word, code, position = line:match("^([^\t]+)\t([^\t]+)\t?(%-?%d*)$")
    if word then return phrase_key(code, word), math.max(1, tonumber(position) or 1) end
end

-- Index only the managed entries and any personal duplicates. Read at filter
-- initialization, not per keystroke, so existing installations need no migration.
function M.index_managed(file)
    local entries, managed = {}, false
    for raw in file:lines() do
        local line = raw:gsub("\r$", "")
        if line == BEGIN then
            managed = true
        elseif line == END then
            managed = false
        elseif managed then
            local key, n = phrase_line(line)
            if key then entries[key] = { n = n, enhanced = true } end
        end
    end
    if not next(entries) then return entries end
    -- In an older file a generated row may have overwritten a personal stabledb row
    -- with the same text and code. Recover its personal slot from the source file.
    if file:seek("set") then
        managed = false
        for raw in file:lines() do
            local line = raw:gsub("\r$", "")
            if line == BEGIN then
                managed = true
            elseif line == END then
                managed = false
            elseif not managed then
                local key, n = phrase_line(line)
                if key and entries[key] then entries[key] = { n = n, enhanced = false } end
            end
        end
    end
    return entries
end

function M.init(env)
    local config = env.engine.schema.config
    env.dictionary = config:get_string("custom_phrase/user_dict") or "custom_phrase"
    env.managed = {}
    if env.dictionary ~= "custom_phrase" or not rime_api or not rime_api.get_user_data_dir then return end
    local dir = rime_api.get_user_data_dir()
    if not dir then return end
    local file = io.open(dir .. "/custom_phrase.txt", "rb")
    if not file then return end
    local ok, entries = pcall(M.index_managed, file)
    file:close()
    if ok then env.managed = entries end
end

local function sort_slots(list)
    table.sort(list, function(a, b)
        if a.n == b.n then return a.order < b.order end
        return a.n < b.n
    end)
end

-- The user table can emit managed entries anywhere in the merged stream.
-- Keep normal candidates lazy; only buffer the managed entries until the end.
function M.reorder(next_candidate, position, emit)
    local personal, enhanced, count = {}, {}, 0
    local function next_ordinary()
        while true do
            local cand = next_candidate()
            if not cand then return nil end
            local n, is_enhanced = position(cand)
            if not is_enhanced then return cand, n end
            enhanced[#enhanced + 1] = {cand = cand, n = n, order = #enhanced + 1}
        end
    end
    local cand, n = next_ordinary()
    local function push(c)
        emit(c)
        count = count + 1
    end
    while cand and cand.type == "chen_pinned" do
        push(cand)
        cand, n = next_ordinary()
    end
    while cand and n do
        personal[#personal + 1] = {cand = cand, n = n, order = #personal + 1}
        cand, n = next_ordinary()
    end
    sort_slots(personal)
    local i = 1
    while cand do
        while personal[i] and personal[i].n <= count + 1 do
            push(personal[i].cand)
            i = i + 1
        end
        push(cand)
        cand = next_ordinary()
    end
    while personal[i] do
        push(personal[i].cand)
        i = i + 1
    end
    sort_slots(enhanced)
    for _, entry in ipairs(enhanced) do emit(entry.cand) end
end

function M.func(input, env)
    local context = env.engine.context
    local segment = context.composition:back()
    local raw = context.input
    local function position(cand)
        local genuine = cand:get_genuine()
        local kind = genuine.type
        if kind ~= "user_table" and kind ~= "completion" then return nil end
        local phrase = genuine:to_phrase()
        if not phrase or phrase.lang_name ~= env.dictionary then return nil end
        -- Native stabledb treats a code ending in a syllable boundary as an
        -- exact DB hit, but emits a completion with the full code in the entry.
        local code = phrase.entry.custom_code:gsub(" +$", "")
        local indexed = env.managed[phrase_key(code, genuine.text)]
        if indexed and indexed.enhanced then return indexed.n, true end
        if kind ~= "user_table" or not segment or cand.start ~= segment.start
            or cand._end ~= segment._end or cand._end ~= #raw then return nil end
        if code ~= raw:sub(segment.start + 1, segment._end) then return nil end
        return indexed and indexed.n or math.max(1, phrase.entry.commit_count)
    end
    local next_candidate, state = input:iter()
    M.reorder(function() return next_candidate(state) end, position, yield)
end

function M.fini(env)
    env.dictionary = nil
    env.managed = nil
end

return M
