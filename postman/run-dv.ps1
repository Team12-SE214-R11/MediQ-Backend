# Run from the repo root on a freshly reset LOCAL dev database, backend running with the dev profile.
$ErrorActionPreference = "Stop"
$base = "http://127.0.0.1:8080/api/v1"
function Sql($q) { docker exec mediq-postgres psql -U mediq -d mediq -At -c $q }

# Test accounts dv1..dv4 (password MediQ@1234, same hash as user1)
Sql "insert into accounts(id,email,username,display_name,password_hash,email_verified,role) select gen_random_uuid(),'dv'||g||'@test.local','dvtest'||g,'DV Test '||g,a.password_hash,true,'NORMAL_USER' from generate_series(1,4) g, accounts a where a.email='user1@gmail.com' on conflict do nothing"

# Fixtures
$dir = Join-Path (Get-Location) "postman\dv"
New-Item -ItemType Directory -Force $dir | Out-Null
[IO.File]::WriteAllText("$dir\doc.pdf", "%PDF-1.4 test")
[IO.File]::WriteAllBytes("$dir\fake.jpg", [byte[]](0x4D, 0x5A, 0x90, 0, 3, 0, 0, 0))
$big = New-Object byte[] 10485761
([byte[]](0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)).CopyTo($big, 0)
[IO.File]::WriteAllBytes("$dir\big.png", $big)

npx newman run postman/TC-DV.postman_collection.json --working-dir postman --reporters cli

Write-Host "`n=== TC-DV-09 (expect one 201 and one 409, then count 1)"
$token = (Invoke-RestMethod -Method Post -Uri "$base/auth/login" -ContentType "application/json" -Body '{"email":"dv4@test.local","password":"MediQ@1234"}').accessToken
$f = @("-X","POST","-H","Authorization: Bearer $token","-F","licenseNumber=DV09","-F","specialty=Cardiology","-F","professionalTitle=Doctor","-F","workplace=Hospital","-F","practiceStartYear=2015","-F","consentAccepted=true","-F","certificateFiles=@postman/fixture.png;type=image/png","-o","NUL","-w","HTTP %{http_code}\n","$base/verification-requests")
curl.exe --parallel --parallel-immediate $f --next $f
Sql "select count(*) from doctor_verifications v join accounts a on a.id=v.account_id where a.email='dv4@test.local' and v.status='PENDING'"

Write-Host "`n=== TC-DV-07 step 1: direct MinIO access (expect 403)"
$key = Sql "select object_key from license_files order by id limit 1"
curl.exe -s -o NUL -w "HTTP %{http_code}\n" "http://127.0.0.1:9000/mediq-private/$key"

Write-Host "`n=== TC-DV-16..20 audit rows (expect 1)"
Sql "select count(*) from audit_logs where action='DOCTOR_PROFILE_VISIBILITY_CHANGED'"
