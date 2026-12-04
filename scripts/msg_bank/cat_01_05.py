"""Categories 1-5 for MinuteMine 5,000-message offline library."""

from .common import make_msg


def _build_from_matrix(
    cat_id: str,
    code: str,
    lenses: list[tuple[str, str, list[str], list[str]]],
    angles: list[tuple[str, str, str, str, str]],
) -> list[dict]:
    """
    25 lenses x 20 angles = 500 unique messages per category.
    lenses: (domain_phrase, stake_clause, profiles, contexts)
    angles: (tone, verb, cue, insight_sentence, reflection_template)
    """
    assert len(lenses) == 25, f"{cat_id} expected 25 lenses, got {len(lenses)}"
    assert len(angles) == 20, f"{cat_id} expected 20 angles, got {len(angles)}"
    out = []
    idx = 1
    for l_idx, (domain, stake, profiles, contexts) in enumerate(lenses):
        for a_idx, (tone, verb, cue, insight, reflect_tpl) in enumerate(angles):
            msg_id = f"mm-{code}-{idx:04d}"
            # Vary headline structure across pairs so no two headlines match
            style = (l_idx * 3 + a_idx) % 4
            if style == 0:
                headline = f"{verb} {domain} {cue}."
            elif style == 1:
                headline = f"{cue.capitalize()}: {verb.lower()} {domain}."
            elif style == 2:
                headline = f"{domain.capitalize()} — {verb.lower()} it {cue}."
            else:
                headline = f"Choose to {verb.lower()} {domain} {cue}."
            headline = headline[0].upper() + headline[1:]
            if len(headline) > 82:
                headline = headline[:79].rstrip(" ,;:-") + "."

            # Vary supporting sentence connector
            conn = (l_idx + a_idx) % 3
            if conn == 0:
                supporting = f"{insight} When it comes to {domain}, {stake}."
            elif conn == 1:
                supporting = f"With {domain}, {stake}. {insight}"
            else:
                supporting = f"{insight} Remember that for {domain}, {stake}."
            if len(supporting) > 215:
                supporting = supporting[:212].rstrip(" ,;:-") + "."

            reflection = reflect_tpl.format(domain=domain)
            if len(reflection) > 135:
                reflection = reflection[:132].rstrip(" ,;:-") + "?"

            out.append(make_msg(msg_id, cat_id, headline, supporting, tone, profiles, contexts, reflection))
            idx += 1
    return out


def cat_01_future_self() -> list[dict]:
    lenses = [
        ("your six-month trajectory", "today's quiet boundary sets the pace", ["personal_development", "working_professional"], ["end_focus_session", "disable_app_rule"]),
        ("next year's confidence", "small refusals compound into real pride", ["personal_development", "general"], ["end_focus_session", "reduce_commitment"]),
        ("your long-term craft", "depth only grows when noise stays outside", ["working_professional", "business_owner"], ["end_focus_session", "disable_app_rule"]),
        ("your personal standard", "private choices shape public outcomes", ["personal_development", "working_professional"], ["delete_app_rule", "reduce_commitment"]),
        ("tomorrow morning's clarity", "ending tonight cleanly lets you wake up proud", ["improve_sleep", "reduce_screen_time"], ["end_focus_session", "disable_app_rule"]),
        ("your five-year vision", "quick convenience rarely funds lasting freedom", ["business_owner", "personal_development"], ["end_focus_session", "delete_app_rule"]),
        ("earned self-trust", "keeping a hard promise builds inner stability", ["personal_development", "student"], ["end_focus_session", "reduce_commitment"]),
        ("your unclaimed potential", "talent stays quiet while attention stays split", ["student", "exam_aspirant"], ["end_focus_session", "disable_app_rule"]),
        ("your next major milestone", "every uninterrupted block brings it closer", ["exam_aspirant", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("your future self's relief", "doing the work now spares tomorrow's version of you", ["student", "working_professional"], ["end_focus_session", "disable_app_rule"]),
        ("the work only you can ship", "creation moves you while scrolling only stalls", ["business_owner", "personal_development"], ["end_focus_session", "delete_app_rule"]),
        ("your quiet ambition", "real drive shows up in closed tabs and finished tasks", ["working_professional", "personal_development"], ["end_focus_session", "disable_app_rule"]),
        ("your compounding skills", "focused repetition beats sporadic bursts of hype", ["student", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("the reputation you are building", "reliability begins with keeping agreements with yourself", ["working_professional", "business_owner"], ["disable_app_rule", "delete_app_rule"]),
        ("your future independence", "every hour reclaimed from feeds buys real options", ["business_owner", "personal_development"], ["end_focus_session", "reduce_commitment"]),
        ("calm mastery", "unhurried focus produces work you never apologize for", ["working_professional", "student"], ["end_focus_session", "disable_app_rule"]),
        ("your breakthrough margin", "progress hides just past the urge to quit early", ["exam_aspirant", "business_owner"], ["end_focus_session", "reduce_commitment"]),
        ("the habits you carry forward", "what you practice tonight becomes automatic next month", ["personal_development", "reduce_screen_time"], ["disable_app_rule", "delete_app_rule"]),
        ("a higher personal ceiling", "raising your ceiling requires guarding your focus floor", ["personal_development", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("your promise to tomorrow", "half-finished work steals peace from your rest", ["improve_sleep", "student"], ["end_focus_session", "disable_app_rule"]),
        ("deep preparation", "opportunity favors the mind that wasn't rented out", ["exam_aspirant", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("your self-respect", "every resisted urge is a deposit in your credibility", ["personal_development", "reduce_screen_time"], ["delete_app_rule", "disable_app_rule"]),
        ("an uncluttered horizon", "stepping back from noise lets real priorities stand out", ["personal_development", "improve_sleep"], ["end_focus_session", "reduce_commitment"]),
        ("your builder's mindset", "builders guard their hours before others claim them", ["business_owner", "working_professional"], ["end_focus_session", "disable_app_rule"]),
        ("a purposeful evening", "how you close tonight shapes how strongly tomorrow starts", ["improve_sleep", "personal_development"], ["end_focus_session", "reduce_commitment"]),
    ]
    angles = [
        ("DIRECT", "Guard", "today", "Your goals deserve more than leftover attention.", "Would your future self thank you for pausing {domain} now?"),
        ("INTENSE", "Defend", "right now", "Short-term comfort is quietly taxing your future.", "What price will you pay later for dropping {domain} today?"),
        ("GENTLE", "Nurture", "steadily", "Steady progress feels quiet while it happens.", "Can you give {domain} five more calm minutes?"),
        ("DIRECT", "Anchor", "first", "Ambition without boundaries stays a daydream.", "What boundary keeps {domain} alive tonight?"),
        ("INTENSE", "Back", "without detour", "You did not come this far to trade focus for trivia.", "Is this detour worth delaying {domain}?"),
        ("GENTLE", "Support", "step by step", "Small, honest effort beats dramatic plans.", "What single step moves {domain} forward right now?"),
        ("DIRECT", "Prioritize", "deliberately", "Direction matters far more than raw speed.", "Does ending early align with {domain}?"),
        ("INTENSE", "Protect", "without excuse", "Every shortcut around your rules dulls your edge.", "Are you protecting {domain} or negotiating it away?"),
        ("GENTLE", "Honor", "before rest", "Give yourself the relief of a finished session.", "How will it feel to finish {domain} cleanly?"),
        ("DIRECT", "Build", "in silence", "Future confidence grows in unglamorous minutes.", "Which version of you wins if you keep {domain} going?"),
        ("INTENSE", "Keep", "while it counts", "Distraction never asks for a year; it asks for ten minutes.", "How many detours has {domain} already absorbed?"),
        ("GENTLE", "Value", "calmly", "You are allowed to take your own goals seriously.", "What matters most about {domain} to you?"),
        ("DIRECT", "Advance", "on purpose", "Results follow the hours you refused to surrender.", "Who benefits if you stay locked in on {domain}?"),
        ("INTENSE", "Sustain", "beyond boredom", "Leaving early trains your mind to fold under mild boredom.", "Can you sit with mild boredom to protect {domain}?"),
        ("GENTLE", "Respect", "with patience", "Peace comes from knowing you kept your word.", "What would make you proud of {domain} tonight?"),
        ("DIRECT", "Fuel", "mid-stride", "Real momentum is fragile; don't snap it casually.", "Why break momentum on {domain} right now?"),
        ("INTENSE", "Claim", "at full focus", "Your future self is watching what you tolerate today.", "Would your future self approve this pause on {domain}?"),
        ("GENTLE", "Steady", "with clarity", "Breathe, reset, and stay with what actually matters.", "What becomes possible if you finish {domain}?"),
        ("DIRECT", "Shape", "tonight", "Great outcomes are built out of ordinary evenings.", "Is tonight going to serve {domain} or drift away?"),
        ("INTENSE", "Invest in", "over impulse", "Stop donating prime energy to passive screens.", "Where belongs your best energy: feeds or {domain}?"),
    ]
    return _build_from_matrix("future_self_ambition", "c01", lenses, angles)


def cat_02_reality_checks() -> list[dict]:
    lenses = [
        ("your bypass attempt", "you installed MinuteMine to stop negotiating with impulses", ["reduce_screen_time", "personal_development"], ["end_focus_session", "disable_app_rule"]),
        ("the 'just five minutes' excuse", "five minutes rarely stays five minutes once autoplay starts", ["reduce_screen_time", "general"], ["disable_app_rule", "delete_app_rule"]),
        ("avoidance dressed as a break", "scrolling isn't rest when your brain leaves more tired", ["improve_sleep", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("your current rationalization", "the urge feels urgent only because you haven't paused", ["personal_development", "reduce_screen_time"], ["end_focus_session", "disable_app_rule"]),
        ("the comfort trap", "easy dopamine lowers your tolerance for meaningful effort", ["student", "exam_aspirant"], ["end_focus_session", "reduce_commitment"]),
        ("your unfinished task", "the work will still wait for you, only with less time left", ["working_professional", "student"], ["end_focus_session", "disable_app_rule"]),
        ("borrowed energy", "late-night scrolling steals tomorrow morning's sharpness", ["improve_sleep", "reduce_screen_time"], ["disable_app_rule", "delete_app_rule"]),
        ("the illusion of catching up", "nothing in that feed will matter to you next Tuesday", ["reduce_screen_time", "general"], ["end_focus_session", "disable_app_rule"]),
        ("the friction you asked for", "this pause exists because your calmer self knew you'd need it", ["personal_development", "general"], ["end_focus_session", "delete_app_rule"]),
        ("the cost of restarting", "one quick check breaks twenty minutes of deep concentration", ["working_professional", "student"], ["end_focus_session", "disable_app_rule"]),
        ("your default habit loop", "boredom triggered a reflex, not a genuine need", ["reduce_screen_time", "personal_development"], ["disable_app_rule", "reduce_commitment"]),
        ("the gap between intent and action", "knowing what to do means nothing if you override your own rule", ["personal_development", "business_owner"], ["end_focus_session", "delete_app_rule"]),
        ("the phantom urgency", "no real emergency lives inside an entertainment feed", ["reduce_screen_time", "working_professional"], ["disable_app_rule", "end_focus_session"]),
        ("your dwindling evening", "autoplay is happy to decide how your night ends", ["improve_sleep", "reduce_screen_time"], ["end_focus_session", "disable_app_rule"]),
        ("half-hearted focus", "splitting attention between work and feeds doubles the stress", ["student", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("the reset illusion", "telling yourself 'I'll start fresh tomorrow' is an old script", ["personal_development", "exam_aspirant"], ["delete_app_rule", "end_focus_session"]),
        ("your quiet frustration", "unlocking early rarely feels as good as you expect", ["reduce_screen_time", "personal_development"], ["end_focus_session", "disable_app_rule"]),
        ("the real bottleneck", "you don't lack time; you leak it in unguarded moments", ["business_owner", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("the easy exit", "walking away from hard work is the habit you're actually practicing", ["student", "personal_development"], ["end_focus_session", "disable_app_rule"]),
        ("noise masquerading as reward", "real rewards leave you proud, not numb", ["reduce_screen_time", "improve_sleep"], ["disable_app_rule", "delete_app_rule"]),
        ("your unguarded attention", "everyone wants your attention; only you can guard it", ["personal_development", "business_owner"], ["end_focus_session", "reduce_commitment"]),
        ("the hidden tax", "every broken rule makes the next rule easier to break", ["personal_development", "reduce_screen_time"], ["delete_app_rule", "disable_app_rule"]),
        ("the comparison spiral", "watching others perform online won't build your own life", ["personal_development", "student"], ["end_focus_session", "disable_app_rule"]),
        ("your focus debt", "delaying the hard part only compounds tomorrow's pressure", ["exam_aspirant", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("this exact decision", "nobody forced this tap; you still hold the steering wheel", ["general", "personal_development"], ["end_focus_session", "disable_app_rule"]),
    ]
    angles = [
        ("INTENSE", "Confront", "honestly", "You didn't set this limit just to outsmart yourself.", "Why are you trying to bypass {domain} right now?"),
        ("DIRECT", "Question", "plainly", "Be honest: is this a real need or a restless reflex?", "What is {domain} actually costing you?"),
        ("INTENSE", "Interrupt", "now", "One more reel and one more excuse always sound the same.", "Have you heard yourself make {domain} before?"),
        ("DIRECT", "Examine", "clearly", "The entertainment will still exist after your work is done.", "Can {domain} wait until your session ends?"),
        ("INTENSE", "Stop", "cold", "Feeds have no finish line; your goals actually do.", "Where does {domain} lead if you give in?"),
        ("DIRECT", "Notice", "right here", "Notice how fast your mind invented a reason to quit.", "Is {domain} a real reason or a convenient excuse?"),
        ("GENTLE", "Pause", "for a breath", "You don't have to obey every impulse that knocks.", "What happens if you let {domain} pass?"),
        ("INTENSE", "Challenge", "directly", "If you won't respect your own boundary, who will?", "Are you willing to back down over {domain}?"),
        ("DIRECT", "Check", "before tapping", "Ask whether you will remember this scroll in two hours.", "Will {domain} matter to you tomorrow morning?"),
        ("INTENSE", "Expose", "without spin", "Procrastination always wears a reasonable disguise.", "What disguise is {domain} wearing right now?"),
        ("DIRECT", "Measure", "truthfully", "You already know how an unplanned scroll ends.", "Has {domain} ever left you feeling sharper?"),
        ("GENTLE", "Steer", "back on course", "A momentary urge doesn't get to cancel your plan.", "Can you steer past {domain} and return to work?"),
        ("INTENSE", "Refuse", "firmly", "Don't trade an hour of pride for ten minutes of noise.", "Is {domain} worth trading away your evening?"),
        ("DIRECT", "Face", "squarely", "Discomfort means you're doing something that matters.", "Are you fleeing mild discomfort through {domain}?"),
        ("INTENSE", "Drop", "immediately", "Negotiating with distraction is how focus dies quietly.", "Why keep negotiating over {domain}?"),
        ("DIRECT", "Verify", "with intent", "You made this rule while your head was clear.", "Did your clearer self want {domain} to win?"),
        ("GENTLE", "Reconsider", "calmly", "There is still time to close this screen and feel proud.", "What if you walked away from {domain} right now?"),
        ("INTENSE", "Break", "this pattern", "Same app, same urge, same regret—unless you stop here.", "Will you break the loop on {domain} today?"),
        ("DIRECT", "Own", "the choice", "You are not powerless; you are just one tap from choosing.", "What deliberate choice beats {domain} right now?"),
        ("INTENSE", "Reject", "the shortcut", "Easy exits never built anything you genuinely wanted.", "Why take the easy exit on {domain}?"),
    ]
    return _build_from_matrix("reality_checks", "c02", lenses, angles)


def cat_03_time_opportunity() -> list[dict]:
    lenses = [
        ("this unrepeatable hour", "another video will always exist, but this hour will not", ["general", "reduce_screen_time"], ["end_focus_session", "disable_app_rule"]),
        ("your prime cognitive window", "wasting peak alertness on passive feeds leaves scraps for real work", ["working_professional", "student"], ["end_focus_session", "reduce_commitment"]),
        ("thirty reclaimed minutes", "half an hour a day adds up to fifteen full days a year", ["personal_development", "reduce_screen_time"], ["disable_app_rule", "delete_app_rule"]),
        ("your evening margin", "these quiet hours are where side projects and degrees are built", ["business_owner", "exam_aspirant"], ["end_focus_session", "disable_app_rule"]),
        ("undivided attention", "context switching taxes every minute before and after a scroll", ["working_professional", "student"], ["end_focus_session", "reduce_commitment"]),
        ("your sleep runway", "delaying shutdown steals recovery from tomorrow's focus", ["improve_sleep", "reduce_screen_time"], ["end_focus_session", "disable_app_rule"]),
        ("this week's momentum", "losing an hour today means rushing twice as hard on Friday", ["working_professional", "exam_aspirant"], ["end_focus_session", "reduce_commitment"]),
        ("the hidden price of 'quick checks'", "ten six-minute checks cost an entire deep-work block", ["reduce_screen_time", "working_professional"], ["disable_app_rule", "delete_app_rule"]),
        ("your creative daylight", "once mental bandwidth is spent on feeds, creation stalls", ["business_owner", "personal_development"], ["end_focus_session", "disable_app_rule"]),
        ("this finite evening", "is this really how you intended to spend tonight?", ["improve_sleep", "general"], ["end_focus_session", "reduce_commitment"]),
        ("the skill-building clock", "every hour spent watching is an hour not practicing", ["student", "working_professional"], ["end_focus_session", "disable_app_rule"]),
        ("your weekend freedom", "finishing now buys guilt-free rest later", ["working_professional", "student"], ["end_focus_session", "reduce_commitment"]),
        ("the compounding calendar", "small daily leaks quietly empty entire months", ["personal_development", "reduce_screen_time"], ["delete_app_rule", "disable_app_rule"]),
        ("the cost of starting over", "getting back into flow takes far longer than staying in it", ["working_professional", "business_owner"], ["end_focus_session", "disable_app_rule"]),
        ("your energy budget", "attention is non-refundable once you spend it on noise", ["general", "personal_development"], ["end_focus_session", "reduce_commitment"]),
        ("the opportunity in front of you", "someone else is using this exact hour to prepare", ["exam_aspirant", "business_owner"], ["end_focus_session", "disable_app_rule"]),
        ("your family and offline life", "time saved from screens returns to real relationships", ["reduce_screen_time", "general"], ["disable_app_rule", "delete_app_rule"]),
        ("this single focus block", "twenty minutes of real effort beats two hours of half-focus", ["student", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("tomorrow's breathing room", "doing the hard work early removes tomorrow's panic", ["exam_aspirant", "working_professional"], ["end_focus_session", "disable_app_rule"]),
        ("your unspent potential", "time never stands still while you decide what matters", ["personal_development", "general"], ["end_focus_session", "reduce_commitment"]),
        ("the real exchange rate", "you are not spending minutes; you are trading pieces of your day", ["reduce_screen_time", "personal_development"], ["disable_app_rule", "delete_app_rule"]),
        ("your deep-work streak", "protecting one block today keeps the whole week intact", ["working_professional", "business_owner"], ["end_focus_session", "reduce_commitment"]),
        ("the quiet morning edge", "early discipline buys calm for the rest of the day", ["student", "improve_sleep"], ["end_focus_session", "disable_app_rule"]),
        ("the value of an uninterrupted hour", "one clean hour accomplishes what three distracted hours cannot", ["working_professional", "student"], ["end_focus_session", "reduce_commitment"]),
        ("what you could finish tonight", "a finished task feels ten times better than an endless feed", ["personal_development", "general"], ["end_focus_session", "disable_app_rule"]),
    ]
    angles = [
        ("DIRECT", "Spend", "wisely", "Every yes to a distraction is a quiet no to your goal.", "What are you saying no to if you spend {domain}?"),
        ("INTENSE", "Stop wasting", "now", "You cannot buy back a wasted hour at any price.", "Why sell {domain} for something forgettable?"),
        ("GENTLE", "Honor", "gently", "Treat your time like something you actually care about.", "How would you love to use {domain}?"),
        ("DIRECT", "Calculate", "clearly", "Look at the real trade: fleeting novelty vs lasting progress.", "Is the trade for {domain} actually worth it?"),
        ("INTENSE", "Reclaim", "immediately", "Algorithms are designed to eat hours without leaving a receipt.", "How much of {domain} are you willing to lose?"),
        ("GENTLE", "Protect", "calmly", "Give your best hours to the things that give back to you.", "What gives back more than {domain}?"),
        ("DIRECT", "Invest", "deliberately", "Where your minutes go, your life quietly follows.", "Where is {domain} taking you tonight?"),
        ("INTENSE", "Refuse to leak", "here", "Small time leaks sink ambitious plans faster than big crises.", "Are you plugging the leak on {domain}?"),
        ("GENTLE", "Keep", "for yourself", "You deserve an evening that belongs to you, not a feed.", "Doesn't {domain} belong to your real life?"),
        ("DIRECT", "Respect", "today", "Time spent intentionally never feels stolen afterward.", "Will you feel good about how you spent {domain}?"),
        ("INTENSE", "Defend", "fiercely", "If you don't price your own time, apps will price it at zero.", "What is {domain} worth to your goals?"),
        ("GENTLE", "Slow down", "for clarity", "Pause long enough to see what this hour could still become.", "What could you finish in {domain}?"),
        ("DIRECT", "Allocate", "with intent", "Great weeks are just protected hours stacked together.", "Does {domain} stack toward your week's goal?"),
        ("INTENSE", "Guard", "relentlessly", "Passive scrolling converts irreplaceable time into zero memory.", "Will you remember anything from trading {domain}?"),
        ("GENTLE", "Save", "for what matters", "Save your attention for work and people you care about.", "Who or what deserves {domain} more?"),
        ("DIRECT", "Audit", "honestly", "Check the return on investment of the tap you're about to make.", "What is the return on {domain}?"),
        ("INTENSE", "Lock in", "before it slips", "Once this window closes, today's chance closes with it.", "Are you letting {domain} slip away?"),
        ("GENTLE", "Treasure", "mindfully", "Notice how peaceful an unhurried, focused block feels.", "Can you stay present with {domain}?"),
        ("DIRECT", "Direct", "purposefully", "Don't let leftover minutes become your whole schedule.", "Are you directing {domain} on purpose?"),
        ("INTENSE", "Seize", "without delay", "Later is the favorite hiding place of unfinished goals.", "Why push {domain} to an imaginary later?"),
    ]
    return _build_from_matrix("time_opportunity_cost", "c03", lenses, angles)


def cat_04_self_commitment() -> list[dict]:
    lenses = [
        ("your earlier promise", "you set this rule before temptation arrived; honor that clarity", ["personal_development", "general"], ["end_focus_session", "disable_app_rule"]),
        ("your word to yourself", "self-trust grows every time you keep a private agreement", ["personal_development", "working_professional"], ["end_focus_session", "delete_app_rule"]),
        ("the boundary you drew", "boundaries only work when you respect them under pressure", ["reduce_screen_time", "personal_development"], ["disable_app_rule", "delete_app_rule"]),
        ("your chosen focus mode", "you asked MinuteMine to hold the line when willpower dips", ["general", "reduce_screen_time"], ["end_focus_session", "reduce_commitment"]),
        ("the standard you set", "standards aren't tested when it's easy; they're tested right here", ["working_professional", "exam_aspirant"], ["end_focus_session", "disable_app_rule"]),
        ("your personal integrity", "doing what you said you'd do when nobody is watching builds strength", ["personal_development", "general"], ["end_focus_session", "delete_app_rule"]),
        ("this active commitment", "you chose this session for a reason; don't let boredom rewrite it", ["student", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("your morning intention", "don't let an evening impulse overrule your morning wisdom", ["improve_sleep", "personal_development"], ["end_focus_session", "disable_app_rule"]),
        ("the rule on this app", "you restricted this app because you saw what it was costing you", ["reduce_screen_time", "general"], ["disable_app_rule", "delete_app_rule"]),
        ("your deliberate plan", "a plan abandoned at the first itch is only a wish", ["business_owner", "exam_aspirant"], ["end_focus_session", "reduce_commitment"]),
        ("your credibility with yourself", "when you keep your own promises, you believe yourself next time", ["personal_development", "student"], ["end_focus_session", "disable_app_rule"]),
        ("the line you swore not to cross", "crossing it once teaches your brain that your rules are optional", ["reduce_screen_time", "personal_development"], ["delete_app_rule", "reduce_commitment"]),
        ("your focus agreement", "staying true to the timer proves you lead your attention", ["working_professional", "student"], ["end_focus_session", "disable_app_rule"]),
        ("the version of you who set this", "that calmer version of you knew exactly why this limit mattered", ["general", "improve_sleep"], ["end_focus_session", "delete_app_rule"]),
        ("your non-negotiable block", "protecting one non-negotiable hour changes your whole day", ["working_professional", "business_owner"], ["end_focus_session", "reduce_commitment"]),
        ("your habit of follow-through", "finishing what you started is a skill you're training right now", ["student", "personal_development"], ["end_focus_session", "disable_app_rule"]),
        ("your quiet resolve", "resolve doesn't shout; it simply closes the screen and continues", ["personal_development", "exam_aspirant"], ["end_focus_session", "reduce_commitment"]),
        ("the contract with your goals", "your goals rely on you keeping the schedule you agreed to", ["exam_aspirant", "business_owner"], ["end_focus_session", "disable_app_rule"]),
        ("your self-command", "commanding your own clicks is harder and nobler than commanding others", ["personal_development", "working_professional"], ["disable_app_rule", "delete_app_rule"]),
        ("this commitment checkpoint", "this screen is a reminder, not a cage—you chose it freely", ["general", "reduce_screen_time"], ["end_focus_session", "reduce_commitment"]),
        ("your honest effort", "honoring the full timer means finishing without shortcuts", ["student", "working_professional"], ["end_focus_session", "disable_app_rule"]),
        ("your personal discipline", "every kept commitment makes the next decision cleaner", ["personal_development", "general"], ["end_focus_session", "delete_app_rule"]),
        ("the reason you started", "remember the exact frustration that made you set this limit", ["reduce_screen_time", "improve_sleep"], ["disable_app_rule", "end_focus_session"]),
        ("your steady character", "character is built in small moments nobody else applauds", ["personal_development", "working_professional"], ["end_focus_session", "reduce_commitment"]),
        ("the finish line you picked", "you picked this duration; prove to yourself you can see it through", ["student", "exam_aspirant"], ["end_focus_session", "disable_app_rule"]),
    ]
    angles = [
        ("DIRECT", "Honor", "right now", "You made this rule in a clear moment; trust that version of you.", "Do you remember why you made {domain}?"),
        ("INTENSE", "Keep", "no matter what", "Breaking your own rule is the fastest way to lose self-trust.", "Why break {domain} for a passing urge?"),
        ("GENTLE", "Remember", "kindly", "You set this up to care for your own priorities.", "Can you honor {domain} for a few more minutes?"),
        ("DIRECT", "Uphold", "deliberately", "A commitment only counts when you feel like breaking it.", "Will you uphold {domain} under pressure?"),
        ("INTENSE", "Stand by", "without flinching", "If your rules bend to every whim, they aren't rules.", "Are you standing by {domain} today?"),
        ("GENTLE", "Respect", "calmly", "Give your past self credit for setting a wise boundary.", "Can you respect {domain} right now?"),
        ("DIRECT", "Follow through on", "cleanly", "Follow-through turns good intentions into real results.", "What happens when you follow through on {domain}?"),
        ("INTENSE", "Defend", "against impulse", "Impulse wants you to forget what you promised yourself.", "Are you letting impulse erase {domain}?"),
        ("GENTLE", "Stay true to", "quietly", "Quietly keeping your word feels deeply grounding.", "How will keeping {domain} feel afterward?"),
        ("DIRECT", "Prove", "with action", "Action is the only proof that a commitment was real.", "What action proves {domain} matters?"),
        ("INTENSE", "Refuse to break", "today", "Don't teach yourself that your promises expire under mild boredom.", "Will you refuse to break {domain}?"),
        ("GENTLE", "Trust", "again", "You chose this boundary because you wanted peace.", "Can you trust {domain} a little longer?"),
        ("DIRECT", "Complete", "fully", "Finishing cleanly leaves zero mental clutter behind.", "Why not complete {domain} as planned?"),
        ("INTENSE", "Hold", "the line on", "Hold the line here; the urge will fade faster than regret.", "Can you hold the line on {domain}?"),
        ("GENTLE", "Support", "your own", "Be on your own side by keeping the promise you made.", "How can you support {domain} right now?"),
        ("DIRECT", "Confirm", "your intent on", "Choose intentionally rather than reacting on autopilot.", "Is breaking {domain} truly intentional?"),
        ("INTENSE", "Protect", "from excuses", "Excuses sound smart in the moment and hollow an hour later.", "Are excuses testing {domain} right now?"),
        ("GENTLE", "Steady", "yourself on", "Take one slow breath and remember why you began.", "What sparked {domain} in the first place?"),
        ("DIRECT", "Back", "your own", "Back your own decision instead of second-guessing mid-session.", "Will you back {domain} to the finish?"),
        ("INTENSE", "Lock in", "to", "Stay locked in; you don't need to renegotiate every ten minutes.", "Can you stop renegotiating {domain}?"),
    ]
    return _build_from_matrix("self_commitment", "c04", lenses, angles)


def cat_05_social_media_algorithm() -> list[dict]:
    lenses = [
        ("infinite scroll", "the feed has no bottom; it is engineered to never let you feel done", ["reduce_screen_time", "general"], ["disable_app_rule", "end_focus_session"]),
        ("autoplay loops", "autoplay decides your next ten minutes before you even notice", ["reduce_screen_time", "improve_sleep"], ["disable_app_rule", "delete_app_rule"]),
        ("variable rewards", "unpredictable clips keep your thumb pulling like a slot lever", ["reduce_screen_time", "personal_development"], ["end_focus_session", "disable_app_rule"]),
        ("short-form video", "thirty-second clips train your mind to resent anything deeper", ["student", "reduce_screen_time"], ["disable_app_rule", "reduce_commitment"]),
        ("algorithmic outrage", "feeds amplify drama because anger keeps you watching longer", ["reduce_screen_time", "improve_sleep"], ["delete_app_rule", "disable_app_rule"]),
        ("pull-to-refresh", "refreshing rarely brings anything new—just another loop", ["reduce_screen_time", "working_professional"], ["disable_app_rule", "end_focus_session"]),
        ("notification badges", "red dots manufacture fake urgency to pull you off real work", ["working_professional", "reduce_screen_time"], ["end_focus_session", "disable_app_rule"]),
        ("recommended reels", "recommendation engines optimize for watch time, not your wellbeing", ["reduce_screen_time", "general"], ["disable_app_rule", "delete_app_rule"]),
        ("social comparison feeds", "curated highlights distort your view of ordinary progress", ["personal_development", "student"], ["disable_app_rule", "end_focus_session"]),
        ("late-night feeds", "bright, fast feeds tell your brain it's midday when you need rest", ["improve_sleep", "reduce_screen_time"], ["end_focus_session", "disable_app_rule"]),
        ("trending noise", "today's viral clip will be completely forgotten by next week", ["reduce_screen_time", "general"], ["disable_app_rule", "reduce_commitment"]),
        ("comment sections", "arguing with strangers online drains energy you need offline", ["reduce_screen_time", "working_professional"], ["delete_app_rule", "disable_app_rule"]),
        ("passive consumption", "watching others build, study, or train isn't the same as doing it", ["student", "business_owner"], ["end_focus_session", "disable_app_rule"]),
        ("attention capture", "thousands of engineers tuned that feed to beat your willpower", ["reduce_screen_time", "personal_development"], ["end_focus_session", "delete_app_rule"]),
        ("micro-distractions", "each quick check fragments your working memory for minutes afterward", ["working_professional", "exam_aspirant"], ["end_focus_session", "disable_app_rule"]),
        ("FOMO loops", "the fear of missing out hides the reality of missing your own life", ["personal_development", "reduce_screen_time"], ["disable_app_rule", "reduce_commitment"]),
        ("endless stories", "ephemeral stories create fake urgency so you check repeatedly", ["reduce_screen_time", "student"], ["disable_app_rule", "delete_app_rule"]),
        ("clickbait headlines", "curiosity gaps exploit your attention without delivering real value", ["reduce_screen_time", "working_professional"], ["end_focus_session", "disable_app_rule"]),
        ("dopamine-chasing reflexes", "mindless swiping numbs boredom while leaving you more restless", ["reduce_screen_time", "improve_sleep"], ["disable_app_rule", "reduce_commitment"]),
        ("manufactured engagement", "your attention is the product being sold when you scroll for free", ["business_owner", "personal_development"], ["end_focus_session", "delete_app_rule"]),
        ("context-switching traps", "jumping between tabs and feeds shreds deep comprehension", ["student", "exam_aspirant"], ["end_focus_session", "disable_app_rule"]),
        ("boredom avoidance", "letting the algorithm fill every quiet second kills original thought", ["personal_development", "business_owner"], ["end_focus_session", "reduce_commitment"]),
        ("the 'one last clip' trap", "the next clip is always queued to look slightly better than the last", ["reduce_screen_time", "general"], ["disable_app_rule", "end_focus_session"]),
        ("hollow entertainment", "passive feeds rarely deliver the rest you're actually looking for", ["improve_sleep", "reduce_screen_time"], ["end_focus_session", "disable_app_rule"]),
        ("algorithmic steering", "when you don't choose your next hour, an algorithm gladly will", ["personal_development", "reduce_screen_time"], ["delete_app_rule", "end_focus_session"]),
    ]
    angles = [
        ("DIRECT", "Outsmart", "today", "Don't let an optimization engine decide how your day ends.", "Who is steering right now: you or {domain}?"),
        ("INTENSE", "Reject", "right now", "That platform profits whether your goals succeed or stall.", "Why hand your prime hours to {domain}?"),
        ("GENTLE", "Step back from", "mindfully", "Notice the pull without needing to follow it.", "What happens if you pause before {domain}?"),
        ("DIRECT", "See through", "clearly", "It feels like a quick break, but it's built to keep you stuck.", "Can you see the hook inside {domain}?"),
        ("INTENSE", "Shut down", "cold", "Feeds have zero interest in your sleep, grades, or peace.", "Does {domain} care about your goals tomorrow?"),
        ("GENTLE", "Unplug from", "gently", "Real rest comes from quiet, not faster stimulation.", "Would stepping away from {domain} feel lighter?"),
        ("DIRECT", "Interrupt", "deliberately", "Awareness is the moment you take your thumb off the lever.", "Are you ready to interrupt {domain}?"),
        ("INTENSE", "Stop feeding", "now", "Every extra minute trains the feed to hook you tighter.", "Why keep feeding {domain} with your attention?"),
        ("GENTLE", "Rest from", "tonight", "Your mind deserves a break from constant novelty.", "Could you give your mind a break from {domain}?"),
        ("DIRECT", "Question", "before opening", "Ask whether you opened this app with a clear purpose.", "Do you have a real purpose for {domain}?"),
        ("INTENSE", "Break free of", "here", "You didn't build your life to become background metrics.", "Will you break free of {domain} right now?"),
        ("GENTLE", "Choose stillness over", "now", "Quiet focus feels unfamiliar at first, then deeply freeing.", "Can you choose stillness over {domain}?"),
        ("DIRECT", "Limit", "intentionally", "Tools serve you best when you set the boundaries.", "Are you using {domain}, or is it using you?"),
        ("INTENSE", "Refuse", "firmly", "Stop letting thirty-second clips dictate your attention span.", "Why let {domain} shrink your focus?"),
        ("GENTLE", "Pause", "and breathe", "The feed will still exist when your day is truly done.", "Can {domain} wait until after your work?"),
        ("DIRECT", "Reclaim focus from", "today", "Your attention belongs to the life you're building offline.", "How much more focus will you give {domain}?"),
        ("INTENSE", "Walk away from", "now", "Every swipe away from your goal is a voluntary detour.", "Ready to walk away from {domain}?"),
        ("GENTLE", "Notice", "without judgment", "Urges rise and fall like waves when you don't feed them.", "Can you watch the urge for {domain} pass?"),
        ("DIRECT", "Close the door on", "for now", "Closing the loop now saves thirty minutes of regret later.", "Will you close the door on {domain}?"),
        ("INTENSE", "Deny", "your time", "Make the algorithm wait while you finish what matters.", "Why not deny {domain} this hour?"),
    ]
    return _build_from_matrix("social_media_algorithm", "c05", lenses, angles)
