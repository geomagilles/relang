let count: Int = await request("stock", 1, 1, 5s)
    catch await request("echo", 7, 1, 5s)
    catch 0;
count
// After 2 resumes: 7
