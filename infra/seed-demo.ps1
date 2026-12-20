<#
.SYNOPSIS
  Seeds demo data (30 movies with poster & backdrop URLs, 3 theaters, 9 screen rooms,
  and upcoming showtimes) into CineFlow via the API Gateway using the seeded ADMIN User.

.DESCRIPTION
  Idempotent: skips movies, theaters, screen rooms, and showtimes that already exist,
  and automatically backfills posterUrl / backdropUrl via PUT /api/v1/movies/{id} for
  previously seeded movies that are missing media URLs.
  Compatible with Windows PowerShell 5.1 and PowerShell 7+.

.EXAMPLE
  .\infra\seed-demo.ps1
  .\infra\seed-demo.ps1 -BaseUrl "http://localhost:8086"
#>
param(
    [string]$BaseUrl = "http://localhost:8086",
    [string]$AdminEmail = "admin@cineflow.local",
    [string]$AdminPassword = "Admin123!"
)

$ErrorActionPreference = "Stop"
$BaseUrl = $BaseUrl.TrimEnd("/")

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Path,
        [object]$Body = $null,
        [hashtable]$Headers = @{}
    )

    $uri = "$BaseUrl$Path"
    $params = @{
        Method      = $Method
        Uri         = $uri
        Headers     = $Headers
        ContentType = "application/json; charset=utf-8"
    }

    if ($null -ne $Body) {
        $json = $Body | ConvertTo-Json -Depth 5
        $params.Body = [System.Text.Encoding]::UTF8.GetBytes($json)
    }

    return Invoke-RestMethod @params
}

Write-Host "1. Signing in as ADMIN ($AdminEmail) at $BaseUrl ..." -ForegroundColor Cyan
$authResponse = Invoke-Api -Method "POST" -Path "/api/v1/auth/login" -Body @{
    email    = $AdminEmail
    password = $AdminPassword
}
$token = $authResponse.accessToken
if ([string]::IsNullOrWhiteSpace($token)) {
    throw "Failed to obtain accessToken from /api/v1/auth/login."
}
$authHeaders = @{ Authorization = "Bearer $token" }
Write-Host "   Signed in as $($authResponse.user.fullName) ($($authResponse.user.role))." -ForegroundColor Green

# 2. Seed 30 movies across 7 genres with curated 2:3 posters and 16:9 backdrops
$tmdbPoster = "https://image.tmdb.org/t/p/w500"
$tmdbBackdrop = "https://image.tmdb.org/t/p/w1280"

$seedMovies = @(
    @{ title = "Dune: Part Two";                      durationMinutes = 166; genre = "Sci-Fi";    releaseDate = "2024-03-01"; posterUrl = "$tmdbPoster/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg"; backdropUrl = "$tmdbBackdrop/xOMo8BRK7PfcJv9JCnx7s5hj0PX.jpg" },
    @{ title = "Interstellar";                        durationMinutes = 169; genre = "Sci-Fi";    releaseDate = "2014-11-07"; posterUrl = "$tmdbPoster/gEU2QniE6E77NI6lCU6MxlNBvIx.jpg"; backdropUrl = "$tmdbBackdrop/xJHokMbljvjADYdit5fK5VQsXEG.jpg" },
    @{ title = "Blade Runner 2049";                   durationMinutes = 164; genre = "Sci-Fi";    releaseDate = "2017-10-06"; posterUrl = "$tmdbPoster/gajva2L0rPYkEWjzgFlBXCAVBE5.jpg"; backdropUrl = "$tmdbBackdrop/ilRyazdMJwN05exqhwK4tMKBYZs.jpg" },
    @{ title = "Arrival";                             durationMinutes = 116; genre = "Sci-Fi";    releaseDate = "2016-11-11"; posterUrl = "$tmdbPoster/x2FJsf1ElAgr63Y3PNPtJrcmpoe.jpg"; backdropUrl = "$tmdbBackdrop/8MUZz7oPXQftFTslZpRP3CVMOoq.jpg" },
    @{ title = "Mad Max: Fury Road";                  durationMinutes = 120; genre = "Action";    releaseDate = "2015-05-15"; posterUrl = "$tmdbPoster/hA2ple9q4qnwxp3hKVNhroipsir.jpg"; backdropUrl = "$tmdbBackdrop/nlCHUWjY9XWbuEUQauCBgnY8ymF.jpg" },
    @{ title = "John Wick: Chapter 4";                durationMinutes = 169; genre = "Action";    releaseDate = "2023-03-24"; posterUrl = "$tmdbPoster/vZloFAK7NmvMGKE7VkF5UHaz0I.jpg";  backdropUrl = "$tmdbBackdrop/7I6VUdPj6tQECNHdviJkUHD2u89.jpg" },
    @{ title = "Top Gun: Maverick";                   durationMinutes = 130; genre = "Action";    releaseDate = "2022-05-27"; posterUrl = "$tmdbPoster/62HCnUTziyWcpDaBO2i1DX17ljH.jpg"; backdropUrl = "$tmdbBackdrop/AaV1YIdWKnjAIAOe8UUKBFm327v.jpg" },
    @{ title = "The Dark Knight";                     durationMinutes = 152; genre = "Action";    releaseDate = "2008-07-18"; posterUrl = "$tmdbPoster/qJ2tW6WMUDux911r6m7haRef0WH.jpg"; backdropUrl = "$tmdbBackdrop/nMKdUUepR0i5zn0y1T4CsSB5chy.jpg" },
    @{ title = "Oppenheimer";                         durationMinutes = 180; genre = "Drama";     releaseDate = "2023-07-21"; posterUrl = "$tmdbPoster/8Gxv8gSFCU0XGDykEGv7zR1n2ua.jpg"; backdropUrl = "$tmdbBackdrop/fm6KqXpk3M2HVveHwCrBSSBaO0V.jpg" },
    @{ title = "Past Lives";                          durationMinutes = 106; genre = "Drama";     releaseDate = "2023-06-02"; posterUrl = "$tmdbPoster/k3waqVXSnvCZWfJYNtdamTgTtTA.jpg"; backdropUrl = "$tmdbBackdrop/vdJFk9HsUTE3pVL9eYftkM5fEOp.jpg" },
    @{ title = "Whiplash";                            durationMinutes = 107; genre = "Drama";     releaseDate = "2014-10-10"; posterUrl = "$tmdbPoster/7fn624j5lj3xTme2SgiLCeuedmO.jpg"; backdropUrl = "$tmdbBackdrop/fRGxZuo7jJUWQsVg9PREb98Aclp.jpg" },
    @{ title = "Parasite";                            durationMinutes = 132; genre = "Thriller";  releaseDate = "2019-05-30"; posterUrl = "$tmdbPoster/7IiTTgloJzvGI1TAYymCfbfl3vT.jpg"; backdropUrl = "$tmdbBackdrop/TU9NIjwzjoKPwQHoHshkFcQUCG.jpg" },
    @{ title = "Gone Girl";                           durationMinutes = 149; genre = "Thriller";  releaseDate = "2014-10-03"; posterUrl = "$tmdbPoster/lv5xShBIDPe7m4ufdlV0IAc7Avk.jpg"; backdropUrl = "$tmdbBackdrop/44immBwzhDVyjn87b3x3l9mlhAD.jpg" },
    @{ title = "Prisoners";                           durationMinutes = 153; genre = "Thriller";  releaseDate = "2013-09-20"; posterUrl = "$tmdbPoster/tuZhZ6biFMr5n9YSVuHOJnNL1uU.jpg"; backdropUrl = "$tmdbBackdrop/b3zVRZ9R2QyV0klRESMLKaBwQqm.jpg" },
    @{ title = "Spider-Man: Across the Spider-Verse"; durationMinutes = 140; genre = "Animation"; releaseDate = "2023-06-02"; posterUrl = "$tmdbPoster/8Vt6mWEReuy4Of61Lnj5Xj704m8.jpg"; backdropUrl = "$tmdbBackdrop/4HodYYKEIsGOdinkGi2Ucz6X9i0.jpg" },
    @{ title = "Spirited Away";                       durationMinutes = 125; genre = "Animation"; releaseDate = "2001-07-20"; posterUrl = "$tmdbPoster/39wmItIWsg5sZMyRUHLkWBcuVCM.jpg"; backdropUrl = "$tmdbBackdrop/bSXfU4dwZyBA1vMmXvejdRXBvuF.jpg" },
    @{ title = "The Wild Robot";                      durationMinutes = 102; genre = "Animation"; releaseDate = "2024-09-27"; posterUrl = "$tmdbPoster/wTnV3PCVW5O92JMrFvvrRcV39RU.jpg"; backdropUrl = "$tmdbBackdrop/4zlOPT9CrtIX05bBIkYxNZsm5zN.jpg" },
    @{ title = "Get Out";                             durationMinutes = 104; genre = "Horror";    releaseDate = "2017-02-24"; posterUrl = "$tmdbPoster/tFXcEccSQMf3lfhfXKSU9iRBpa3.jpg"; backdropUrl = "$tmdbBackdrop/b6ZJZHUdMEFECvGiDpJjlfUWela.jpg" },
    @{ title = "A Quiet Place";                       durationMinutes = 90;  genre = "Horror";    releaseDate = "2018-04-06"; posterUrl = "$tmdbPoster/nAU74GmpUk7t5iklEp3bufwDq4n.jpg"; backdropUrl = "$tmdbBackdrop/roYyPiQDQKmIKUEhO912693tSja.jpg" },
    @{ title = "The Grand Budapest Hotel";            durationMinutes = 99;  genre = "Comedy";    releaseDate = "2014-03-28"; posterUrl = "$tmdbPoster/eWdyYQreja6JGCzqHWXpWHDrrPo.jpg"; backdropUrl = "$tmdbBackdrop/kYgQzzjNis5jJalYtIHgrom0gOx.jpg" },
    @{ title = "Avengers: Endgame";                   durationMinutes = 181; genre = "Action";    releaseDate = "2019-04-26"; posterUrl = "$tmdbPoster/or06FN3Dka5tukK1e9sl16pB3iy.jpg"; backdropUrl = "$tmdbBackdrop/7RyHsO4yDXtBv1zUU3mTpHeQ0d5.jpg" },
    @{ title = "Spider-Man: No Way Home";             durationMinutes = 148; genre = "Action";    releaseDate = "2021-12-17"; posterUrl = "$tmdbPoster/1g0dhYtq4irTY1GPXvft6k4YLjm.jpg"; backdropUrl = "$tmdbBackdrop/14QbnygCuTO0vl7CAFmPf1fgZfV.jpg" },
    @{ title = "Deadpool & Wolverine";                durationMinutes = 128; genre = "Action";    releaseDate = "2024-07-26"; posterUrl = "$tmdbPoster/8cdWjvZQUExUUTzyp4t6EDMubfO.jpg"; backdropUrl = "$tmdbBackdrop/yDHYTfA3R0jFYba16jBB1ef8oIt.jpg" },
    @{ title = "Guardians of the Galaxy Vol. 3";      durationMinutes = 150; genre = "Sci-Fi";    releaseDate = "2023-05-05"; posterUrl = "$tmdbPoster/r2J02Z2OpNTctfOSN1Ydgii51I3.jpg"; backdropUrl = "$tmdbBackdrop/5YZbUmjbMa3ClvSW1Wj3D6XGolb.jpg" },
    @{ title = "Avengers: Infinity War";              durationMinutes = 149; genre = "Action";    releaseDate = "2018-04-27"; posterUrl = "$tmdbPoster/7WsyChQLEftFiDOVTGkv3hFpyyt.jpg"; backdropUrl = "$tmdbBackdrop/mDfJG3LC3Dqb67AZ52x3Z0jU0uB.jpg" },
    @{ title = "Avatar: The Way of Water";            durationMinutes = 192; genre = "Sci-Fi";    releaseDate = "2022-12-16"; posterUrl = "$tmdbPoster/t6HIqrRAclMCA60NsSmeqe9RmNV.jpg"; backdropUrl = "$tmdbBackdrop/8rpDcsfLJypbO6vREc0547VKqEv.jpg" },
    @{ title = "Inside Out 2";                        durationMinutes = 96;  genre = "Animation"; releaseDate = "2024-06-14"; posterUrl = "$tmdbPoster/vpnVM9B6NMmQpWeZvzLvDESb2QY.jpg"; backdropUrl = "$tmdbBackdrop/xg27NrXi7VXCGUr7MG75UqLl6Vg.jpg" },
    @{ title = "Inception";                           durationMinutes = 148; genre = "Sci-Fi";    releaseDate = "2010-07-16"; posterUrl = "$tmdbPoster/oYuLEt3zVCKq57qu2F8dT7NIa6f.jpg"; backdropUrl = "$tmdbBackdrop/8ZTVqvKDQ8emSGUEMjsS4yHAwrp.jpg" },
    @{ title = "Everything Everywhere All at Once";   durationMinutes = 139; genre = "Sci-Fi";    releaseDate = "2022-03-25"; posterUrl = "$tmdbPoster/w3LxiVYdWWRvEVdn5RYq6jIqkb1.jpg"; backdropUrl = "$tmdbBackdrop/ss0Os3uWJfQAENILHZUdX8Tt1OC.jpg" },
    @{ title = "Poor Things";                         durationMinutes = 141; genre = "Drama";     releaseDate = "2023-12-08"; posterUrl = "$tmdbPoster/kCGlIMHnOm8JPXq3rXM6c5wMxcT.jpg"; backdropUrl = "$tmdbBackdrop/bQS43HSLZzMjZkcHJz4fGc7fNdz.jpg" }
)

Write-Host "2. Seeding $($seedMovies.Count) movies ..." -ForegroundColor Cyan
$existingMovies = Invoke-Api -Method "GET" -Path "/api/v1/movies"
$moviesByTitle = @{}
foreach ($m in @($existingMovies)) {
    if ($null -ne $m -and -not [string]::IsNullOrWhiteSpace($m.title)) {
        $moviesByTitle[$m.title] = $m
    }
}

$createdMovies = 0
$updatedMovies = 0
$allMovies = @()
foreach ($movie in $seedMovies) {
    if ($moviesByTitle.ContainsKey($movie.title)) {
        $existing = $moviesByTitle[$movie.title]
        $missingPoster = [string]::IsNullOrWhiteSpace($existing.posterUrl)
        $missingBackdrop = [string]::IsNullOrWhiteSpace($existing.backdropUrl)
        if ($missingPoster -or $missingBackdrop) {
            $updateBody = @{
                title           = $existing.title
                durationMinutes = $existing.durationMinutes
                genre           = $existing.genre
                releaseDate     = $existing.releaseDate
                posterUrl       = if ($missingPoster) { $movie.posterUrl } else { $existing.posterUrl }
                backdropUrl     = if ($missingBackdrop) { $movie.backdropUrl } else { $existing.backdropUrl }
            }
            $updated = Invoke-Api -Method "PUT" -Path "/api/v1/movies/$($existing.id)" -Body $updateBody -Headers $authHeaders
            $moviesByTitle[$updated.title] = $updated
            $allMovies += $updated
            $updatedMovies++
            Start-Sleep -Milliseconds 40
        } else {
            $allMovies += $existing
        }
    } else {
        $created = Invoke-Api -Method "POST" -Path "/api/v1/movies" -Body $movie -Headers $authHeaders
        $moviesByTitle[$created.title] = $created
        $allMovies += $created
        $createdMovies++
        Start-Sleep -Milliseconds 40
    }
}
Write-Host "   Movies ready: $($allMovies.Count) total ($createdMovies newly created, $updatedMovies media-backfilled)." -ForegroundColor Green

# 3. Seed 3 theaters + 3 screen rooms each (9 rooms total)
$seedTheaters = @(
    @{ name = "CineFlow District 1";  address = "72 Le Thanh Ton, District 1, Ho Chi Minh City" },
    @{ name = "CineFlow Landmark 81"; address = "720A Dien Bien Phu, Binh Thanh, Ho Chi Minh City" },
    @{ name = "CineFlow Thu Duc";     address = "240 Pham Van Dong, Thu Duc City" }
)
$roomNames = @("Room 1", "Room 2", "Room 3")

Write-Host "3. Seeding theaters and screen rooms ..." -ForegroundColor Cyan
$existingTheaters = Invoke-Api -Method "GET" -Path "/api/v1/theaters"
$theatersByName = @{}
foreach ($t in @($existingTheaters)) {
    if ($null -ne $t -and -not [string]::IsNullOrWhiteSpace($t.name)) {
        $theatersByName[$t.name] = $t
    }
}

$allRooms = @()
$createdTheaters = 0
$createdRooms = 0

foreach ($theaterDef in $seedTheaters) {
    if ($theatersByName.ContainsKey($theaterDef.name)) {
        $theater = $theatersByName[$theaterDef.name]
    } else {
        $theater = Invoke-Api -Method "POST" -Path "/api/v1/theaters" -Body $theaterDef -Headers $authHeaders
        $theatersByName[$theater.name] = $theater
        $createdTheaters++
        Start-Sleep -Milliseconds 40
    }

    $existingRooms = Invoke-Api -Method "GET" -Path "/api/v1/theaters/$($theater.id)/rooms"
    $roomsByName = @{}
    foreach ($r in @($existingRooms)) {
        if ($null -ne $r -and -not [string]::IsNullOrWhiteSpace($r.name)) {
            $roomsByName[$r.name] = $r
        }
    }

    foreach ($roomName in $roomNames) {
        if ($roomsByName.ContainsKey($roomName)) {
            $allRooms += $roomsByName[$roomName]
        } else {
            $room = Invoke-Api -Method "POST" -Path "/api/v1/theaters/$($theater.id)/rooms" -Body @{ name = $roomName } -Headers $authHeaders
            $allRooms += $room
            $createdRooms++
            Start-Sleep -Milliseconds 40
        }
    }
}
Write-Host "   Theaters ready: $($seedTheaters.Count) ($createdTheaters new). Screen rooms ready: $($allRooms.Count) ($createdRooms new)." -ForegroundColor Green

# 4. Seed non-overlapping showtimes across the next 5 days for all 30 movies
Write-Host "4. Seeding upcoming showtimes across 5 days ..." -ForegroundColor Cyan
$existingShowtimes = Invoke-Api -Method "GET" -Path "/api/v1/showtimes"
$existingKeys = @{}
foreach ($st in @($existingShowtimes)) {
    if ($null -ne $st -and -not [string]::IsNullOrWhiteSpace($st.startTime)) {
        $parsedStart = [DateTimeOffset]::Parse($st.startTime).ToOffset([TimeSpan]::FromHours(7))
        $key = "$($st.roomId)|$($parsedStart.ToString('yyyy-MM-ddTHH:mm'))"
        $existingKeys[$key] = $true
    }
}

$timeSlots = @(
    @{ hour = 10; minute = 0;  price = 85000 },
    @{ hour = 14; minute = 0;  price = 95000 },
    @{ hour = 18; minute = 0;  price = 110000 },
    @{ hour = 21; minute = 30; price = 105000 }
)

$baseDate = (Get-Date).Date
$createdShowtimes = 0
$skippedShowtimes = 0
$movieCursor = 0

# Schedule across day +1 .. day +5 (4 slots/day * 9 rooms = 36 showtimes/day -> every movie gets ~6 showtimes)
for ($dayOffset = 1; $dayOffset -le 5; $dayOffset++) {
    $date = $baseDate.AddDays($dayOffset)
    foreach ($room in $allRooms) {
        foreach ($slot in $timeSlots) {
            $movie = $allMovies[$movieCursor % $allMovies.Count]
            $movieCursor++

            $startLocal = New-Object System.DateTimeOffset(
                $date.Year, $date.Month, $date.Day,
                $slot.hour, $slot.minute, 0,
                [TimeSpan]::FromHours(7)
            )
            $key = "$($room.id)|$($startLocal.ToString('yyyy-MM-ddTHH:mm'))"
            if ($existingKeys.ContainsKey($key)) {
                $skippedShowtimes++
                continue
            }

            try {
                $null = Invoke-Api -Method "POST" -Path "/api/v1/showtimes" -Body @{
                    movieId   = $movie.id
                    roomId    = $room.id
                    startTime = $startLocal.ToString("yyyy-MM-ddTHH:mm:sszzz")
                    basePrice = $slot.price
                } -Headers $authHeaders
                $existingKeys[$key] = $true
                $createdShowtimes++
                Start-Sleep -Milliseconds 45
            } catch {
                Write-Warning "Skipped showtime ($key, movie=$($movie.title)): $($_.Exception.Message)"
                $skippedShowtimes++
            }
        }
    }
}

Write-Host "   Showtimes created: $createdShowtimes (skipped existing/conflicting: $skippedShowtimes)." -ForegroundColor Green
Write-Host ""
Write-Host "Done! Open your frontend at http://localhost:5173/ to explore 30 movies with posters and test booking." -ForegroundColor Yellow
