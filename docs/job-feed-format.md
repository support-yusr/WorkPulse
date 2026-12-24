# Job feed format (`workpulse.jobfeed/1`)

A plain JSON file any producer can write: the `kheira-job-search` Claude scheduled task, a person, or another script. Upload with `collector/upload_feed.py`, or import directly in the app (Jobs > + > Import a job feed file).

```json
{
  "schema": "workpulse.jobfeed/1",
  "generated_at": "2026-12-24T07:10:00+03:00",
  "generator": "claude-scheduled-task:kheira-job-search",
  "jobs": [
    {
      "title": "Graduate Hire 2027",
      "company": "Technip Energies",
      "apply_url": "https://qa.linkedin.com/jobs/view/graduate-hire-2027-at-technip-energies-4494790300",
      "source": "LinkedIn",
      "location": "Doha, Qatar", "city": "Doha", "country": "QA",
      "employment_type": "full_time",
      "experience_level": "entry",
      "experience_text": "Graduated in 2026 or graduating within 2027",
      "industry": "Engineering services",
      "summary": "Two-year structured graduate training programme.",
      "posted_at": null,
      "deadline": null,
      "verification": "verified",
      "verification_note": "Posting read 23 Dec 2026; posted about 4 weeks earlier",
      "nationality_restriction": null,
      "salary_text": null,
      "track": "12 Other / graduate schemes",
      "cv_variant": "graduate engineering"
    }
  ]
}
```

| Field | Required | Rules |
|---|---|---|
| `title`, `company`, `source` | yes | non-empty |
| `apply_url` | yes | absolute `http(s)` link actually seen; tracking parameters are stripped |
| `country` | no | ISO 3166-1 alpha-2 (`QA`, `SA`, `BH`) |
| `employment_type` | no | `full_time` `part_time` `contract` `internship` `temporary` `other` |
| `experience_level` | no | `internship` `entry` `junior` `mid` `senior` `unknown` |
| `posted_at`, `deadline` | no | `YYYY-MM-DD` only. A relative date ("2 weeks ago") is **not** a date: leave null and say it in `verification_note`. |
| `verification` | no | `verified` only if the posting itself was read |
| `nationality_restriction` | no | the posting's own wording. Also detected automatically from phrases such as "Qatari nationals only", "Qatarization". |
| `track`, `cv_variant`, `salary_text`, `notes` | no | stored in `extra`, shown on the job's detail screen |

Unknown values must be `null` or omitted, never estimated. Invalid entries are rejected individually and reported; valid ones still upload. Duplicates are merged by a key of normalised title + company + city, shared by the collector, the uploader and the app.
