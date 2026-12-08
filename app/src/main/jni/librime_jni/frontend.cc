#include "frontend.h"

#include <rime/context.h>
#include <rime/gear/translator_commons.h>
#include <rime/language.h>
#include <rime/menu.h>
#include <rime/schema.h>
#include <rime/service.h>

using namespace rime;

size_t rime_get_highlighted_candidate_index(RimeSessionId session_id) {
  an<Session> session(Service::instance().GetSession(session_id));
  if (!session) return 0;
  Context* ctx = session->context();
  if (!ctx || !ctx->HasMenu()) return 0;
  auto& seg(ctx->composition().back());
  return seg.selected_index;
}

std::vector<int> rime_get_candidate_ends(RimeSessionId session_id,
                                         int start_index, int limit) {
  an<Session> session(Service::instance().GetSession(session_id));
  if (!session || start_index < 0 || limit <= 0) return {};
  Context* ctx = session->context();
  if (!ctx || !ctx->HasMenu() || ctx->composition().empty()) return {};
  auto& seg = ctx->composition().back();
  auto menu = seg.menu;
  if (!menu) return {};
  menu->Prepare(static_cast<size_t>(start_index) + limit);
  std::vector<int> result{static_cast<int>(seg.start),
                          static_cast<int>(seg.end)};
  for (size_t i = start_index; i < menu->candidate_count() &&
                               i < static_cast<size_t>(start_index) + limit;
       ++i) {
    result.push_back(static_cast<int>(menu->GetCandidateAt(i)->end()));
  }
  return result;
}

std::string rime_get_custom_phrase_candidate(RimeSessionId session_id,
                                             int index, bool global) {
  an<Session> session(Service::instance().GetSession(session_id));
  if (!session || index < 0) return {};
  auto* ctx = session->context();
  if (!ctx || !ctx->HasMenu()) return {};
  auto& seg = ctx->composition().back();
  size_t candidate_index = index;
  if (!global) {
    auto* schema = session->schema();
    if (!schema || schema->page_size() <= 0 || index >= schema->page_size())
      return {};
    const size_t page_size = schema->page_size();
    candidate_index += seg.selected_index / page_size * page_size;
  }
  if (!seg.menu) return {};
  auto candidate = seg.menu->GetCandidateAt(candidate_index);
  if (!candidate) return {};
  // The outer candidate can be a deduplicated or simplified shadow. Match
  // the actual custom-table entry, not just the display text or raw input.
  std::string key;
  for (const auto& item : Candidate::GetGenuineCandidates(candidate)) {
    auto phrase = As<Phrase>(item);
    if (!phrase || !phrase->language() ||
        phrase->language()->name() != "custom_phrase" ||
        (phrase->type() != "user_table" && phrase->type() != "completion"))
      continue;
    auto code = phrase->entry().custom_code;
    auto last = code.find_last_not_of(' ');
    if (last == std::string::npos) continue;
    code.erase(last + 1);
    auto entry = phrase->text() + '\t' + code;
    if (!key.empty() && key != entry) return {};
    key = std::move(entry);
  }
  return key.empty() ? std::string{} : candidate->text() + '\t' + key;
}
