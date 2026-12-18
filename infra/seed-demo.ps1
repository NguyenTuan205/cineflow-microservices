<#
.SYNOPSIS
  Seeds demo data (20 movies, 3 theaters, 9 screen rooms, and upcoming showtimes)
  into CineFlow via the API Gateway using the seeded ADMIN User.

.DESCRIPTION
  Idempotent: skips movies, theaters, screen rooms, and showtimes that already exist.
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

# 2. Seed 20 movies across 7 genres
$seedMovies = @(
    @{ title = "Dune: Part Two";                  durationMinutes = 166; genre = "Sci-Fi";    releaseDate = "2024-03-01" },
    @{ title = "Interstellar";                    durationMinutes = 169; genre = "Sci-Fi";    releaseDate = "2014-11-07" },
    @{ title = "Blade Runner 2049";               durationMinutes = 164; genre = "Sci-Fi";    releaseDate = "2017-10-06" },
    @{ title = "Arrival";                         durationMinutes = 116; genre = "Sci-Fi";    releaseDate = "2016-11-11" },
    @{ title = "Mad Max: Fury Road";              durationMinutes = 120; genre = "Action";    releaseDate = "2015-05-15" },
    @{ title = "John Wick: Chapter 4";            durationMinutes = 169; genre = "Action";    releaseDate = "2023-03-24" },
    @{ title = "Top Gun: Maverick";               durationMinutes = 130; genre = "Action";    releaseDate = "2022-05-27" },
    @{ title = "The Dark Knight";                 durationMinutes = 152; genre = "Action";    releaseDate = "2008-07-18" },
    @{ title = "Oppenheimer";                     durationMinutes = 180; genre = "Drama";     releaseDate = "2023-07-21" },
    @{ title = "Past Lives";                      durationMinutes = 106; genre = "Drama";     releaseDate = "2023-06-02" },
    @{ title = "Whiplash";                        durationMinutes = 107; genre = "Drama";     releaseDate = "2014-10-10" },
    @{ title = "Parasite";                        durationMinutes = 132; genre = "Thriller";  releaseDate = "2019-05-30" },
    @{ title = "Gone Girl";                       durationMinutes = 149; genre = "Thriller";  releaseDate = "2014-10-03" },
    @{ title = "Prisoners";                       durationMinutes = 153; genre = "Thriller";  releaseDate = "2013-09-20" },
    @{ title = "Spider-Man: Across the Spider-Verse"; durationMinutes = 140; genre = "Animation"; releaseDate = "2023-06-02" },
    @{ title = "Spirited Away";                   durationMinutes = 125; genre = "Animation"; releaseDate = "2001-07-20" },
    @{ title = "The Wild Robot";                  durationMinutes = 102; genre = "Animation"; releaseDate = "2024-09-27" },
    @{ title = "Get Out";                         durationMinutes = 104; genre = "Horror";    releaseDate = "2017-02-24" },
    @{ title = "A Quiet Place";                   durationMinutes = 90;  genre = "Horror";    releaseDate = "2018-04-06" },
    @{ title = "The Grand Budapest Hotel";        durationMinutes = 99;  genre = "Comedy";    releaseDate = "2014-03-28" }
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
$allMovies = @()
foreach ($movie in $seedMovies) {
    if ($moviesByTitle.ContainsKey($movie.title)) {
        $allMovies += $moviesByTitle[$movie.title]
    } else {
        $created = Invoke-Api -Method "POST" -Path "/api/v1/movies" -Body $movie -Headers $authHeaders
        $moviesByTitle[$created.title] = $created
        $allMovies += $created
        $createdMovies++
        Start-Sleep -Milliseconds 40
    }
}
Write-Host "   Movies ready: $($allMovies.Count) total ($createdMovies newly created)." -ForegroundColor Green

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

# 4. Seed non-overlapping showtimes across the next 5 days for all 20 movies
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

# Schedule across day +1 .. day +5 (4 slots/day * 9 rooms = 36 showtimes/day -> every movie gets ~9 showtimes)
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
Write-Host "Done! Open your frontend at http://localhost:5173/movies to browse 20 movies and test booking." -ForegroundColor Yellow
