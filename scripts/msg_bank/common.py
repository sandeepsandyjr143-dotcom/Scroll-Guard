"""Shared helpers and schema constants for MinuteMine 5,000-message library."""

CATEGORIES = [
    ("future_self_ambition", "Future Self and Ambition"),
    ("reality_checks", "Hard-Hitting Reality Checks"),
    ("time_opportunity_cost", "Time and Opportunity Cost"),
    ("self_commitment", "Self-Commitment and Promises"),
    ("social_media_algorithm", "Social Media and Algorithm Awareness"),
    ("comeback_resilience", "Comeback and Resilience"),
    ("student_exam", "Student and Exam Motivation"),
    ("career_business", "Career, Business and Entrepreneurship"),
    ("psychological_reflection", "Psychological Reflection Questions"),
    ("discipline_growth", "Discipline and Personal Growth"),
]


def make_msg(
    msg_id: str,
    category_id: str,
    headline: str,
    supporting: str,
    tone: str,
    profiles: list[str],
    contexts: list[str],
    reflection: str | None = None,
) -> dict:
    return {
        "id": msg_id,
        "categoryId": category_id,
        "headline": headline.strip(),
        "supportingMessage": supporting.strip(),
        "tone": tone,
        "profiles": profiles,
        "contexts": contexts,
        "reflectionQuestion": reflection.strip() if reflection else None,
        "version": 1,
    }
