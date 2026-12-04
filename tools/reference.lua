-- Run with the target orgmode checkout on Neovim's runtimepath.
local path = assert(vim.env.AGENDA_FIXTURE, "Set AGENDA_FIXTURE to work.org")
local cfg = require('orgmode.config')
cfg:extend({
  org_todo_keywords = { 'NEXT', 'ACTIVE', 'TODO', 'WATCH', 'SOMEDAY', '|', 'WAITING', 'DONE', 'CANCELLED' },
  org_agenda_use_time_grid = false,
  org_agenda_skip_deadline_if_done = true,
  org_agenda_sorting_strategy = { agenda = {'time-up', 'priority-down', 'category-keep'}, todo = {'todo-state-up', 'category-up'} },
})
local Date = require('orgmode.objects.date')
local frozen = os.time({year=2026,month=12,day=3,hour=12})
local original = os.time
os.time = function(args) return args and original(args) or frozen end
local index = require('orgmode.files.index'):new()
index.data = { files = {} }
index:rebuild_file(path, vim.fn.readfile(path))
local opts = { files = {index=index}, from=Date.today(), span='day' }
local view = require('orgmode.agenda.types.agenda'):new(opts)
local day = view:_get_agenda_days()[1]
local results = {}
for _, item in ipairs(day.agenda_items) do
  table.insert(results, 'Agenda\t' .. item.headline:get_range().start_line)
end
local function extract(view, key, membership)
  local lines = {}
  for _, item in ipairs(view:_get_headlines()) do table.insert(lines, item:get_range().start_line) end
  if membership then table.sort(lines) end
  for _, line in ipairs(lines) do table.insert(results, key .. '\t' .. line) end
end
extract(require('orgmode.agenda.types.todo'):new(opts), 'TODO')
local Filter = require('orgmode.agenda.types.todo_filter')
for _, state in ipairs({'WATCH', 'WAITING', 'CANCELLED'}) do
  extract(Filter:new(vim.tbl_extend('force', opts, {todo_keyword=state})), state)
end
extract(Filter:new(vim.tbl_extend('force', opts, {todo_type='DONE', exclude_categories={'weekly', 'daily'}})), 'done')
for _, name in ipairs({'project','WARNING','NEXT','SOMEDAY'}) do
  local query = ({ project='+project', WARNING='+warning' })[name] or '/' .. name
  -- Assert tag membership independently of the desktop file-row priority comparator.
  local options = vim.tbl_extend('force', opts, {match_query=query, sorting_strategy={}})
  extract(require('orgmode.agenda.types.tags'):new(options), name, true)
end
io.write(table.concat(results, '\n') .. '\n')
