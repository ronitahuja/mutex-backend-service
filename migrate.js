const { MongoClient } = require('mongodb');

async function migrate() {
    const client = new MongoClient('mongodb://localhost:27017');
    await client.connect();
    console.log('Connected');
    const db = client.db('mutex');

    const projects = db.collection('projects');
    const projectSessions = db.collection('project_sessions');
    const templates = db.collection('templates');
    const recruiterProjects = db.collection('recruiter_projects');

    // 1. Move Candidate Projects
    const candidateDocs = await projects.find({ userId: { $exists: true } }).toArray();
    console.log(`Found ${candidateDocs.length} candidate projects.`);
    if (candidateDocs.length > 0) {
        for (let doc of candidateDocs) {
            doc._class = 'com.mutex.project.model.ProjectSession';
            await projectSessions.insertOne(doc);
        }
        await projects.deleteMany({ userId: { $exists: true } });
        console.log('Migrated candidate projects to project_sessions.');
    }

    // 2. Move Templates
    const templateDocs = await templates.find({}).toArray();
    console.log(`Found ${templateDocs.length} templates.`);
    if (templateDocs.length > 0) {
        for (let doc of templateDocs) {
            doc._class = 'com.mutex.project.model.Project';
            doc.isPublic = true;
            await projects.insertOne(doc);
        }
        await templates.deleteMany({});
        console.log('Migrated templates to projects.');
    }

    // 3. Move Recruiter Projects
    const recDocs = await recruiterProjects.find({}).toArray();
    console.log(`Found ${recDocs.length} recruiter projects.`);
    if (recDocs.length > 0) {
        for (let doc of recDocs) {
            doc._class = 'com.mutex.project.model.Project';
            doc.isPublic = false;
            if (doc.recruiterId) {
                doc.ownerId = doc.recruiterId;
                delete doc.recruiterId;
            }
            await projects.insertOne(doc);
        }
        await recruiterProjects.deleteMany({});
        console.log('Migrated recruiter projects to projects.');
    }

    console.log('Migration completed!');
    await client.close();
}

migrate().catch(console.error);
